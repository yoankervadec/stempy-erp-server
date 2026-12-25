# Stempy ERP API: manual testing guide

How to call the server by hand (Postman, curl): what the client must send, what comes back, and what to try.

A ready-made Postman collection lives next to this file: `docs/postman/stempy-erp.postman_collection.json` (Postman → Import). It stores the session token after login and threads ids and versions between requests.

---

## 1. Before you start

**Start the server**

```bash
./mvnw -q package -DskipTests
java -jar app/target/stempy-erp-server.jar          # http://localhost:8080 (server.port)
```

**An account that can do things.** You need a user with a password and a role in a company:

```bash
java -jar app/target/stempy-erp-server.jar set-password U1                  # prompts twice, no echo
java -jar app/target/stempy-erp-server.jar assign-role U1 LCS ADMINISTRATOR  # every permission in LCS
```

Your dev database already has `U1` with a password and `ADMINISTRATOR` in company `LCS` (id 1).

**Reference data products need.** A product points at a currency and a unit of measure. Both lists are each company's own; add them through their routes (§5), in each company, as a user with `masterdata.currency.create` / `masterdata.unitOfMeasure.create`:

```http
POST /masterdata/currencies        { "code": "CAD", "name": "Canadian dollar" }
POST /masterdata/units-of-measure  { "code": "UN", "description": "Unit" }
```

In Postman, run Currencies > Create currency and Units of measure > Create unit: they store `currencyId` and `unitOfMeasureId` for Create product (both default to 1 if the rows already exist). Rows inserted by SQL before migration V16 are kept (their name / description start as their code).

Optional, to test permissions and multiple companies, see §13.

---

## 2. Conventions every request follows

| What | Rule |
| --- | --- |
| Base URL | `http://localhost:8080` |
| Body | JSON. Send `Content-Type: application/json` (Postman's raw/JSON does it). |
| Authentication | `Authorization: Bearer <token>`, the token from `POST /auth/login`. |
| Company | `X-Company-Id: <id>` picks the company the request acts in. Optional: without it the server uses your default company (or your only working one). Id 1 is the SYSTEM company, for administration only (§4, login). |
| Request id | Every response has `X-Request-Id`; send your own to correlate with the server log (it is printed on each log line). |
| Times | ISO-8601 UTC instants: `2026-11-22T15:04:05Z`. Whole seconds. |
| Decimals | Returned as JSON **strings** (`"0.2500"`) so no precision is lost. Send them as strings or numbers. |
| Ids | Integers, assigned by the server. |

**Login must be sent WITHOUT an `Authorization` header.** Any request carrying a bad or expired token gets `401 SESSION_INVALID`, even on public routes. (The collection's login request is set to "No Auth" for this reason.)

### Errors

Every error has the same shape (RFC 7807, `Content-Type: application/problem+json`):

```json
{
  "type": "urn:stempy:problem:validation_failed",
  "title": "Unprocessable Entity",
  "status": 422,
  "detail": "Validation failed",
  "instance": "/masterdata/products",
  "code": "VALIDATION_FAILED",
  "requestId": "3f0c9a5e-...",
  "errors": [
    { "field": "name", "code": "REQUIRED", "message": "is required" },
    { "field": "unitAmount", "code": "TOO_SMALL", "message": "must be at least 0" }
  ]
}
```

`code` is the stable thing to test against; `errors` only appears on validation failures and lists **every** field problem at once (at most one per field).

**Calling from a browser page (CORS).** The server answers cross-origin requests only from the origins in `server.cors.origins` (comma-separated full origins; never `*`, no trailing `/`). It allows `app://stempy` (the desktop client's packaged page) and `http://localhost:5173` (its Vite dev server): a dev server on another port must be added there. Preflights for `QUERY` and the headers above are answered; `ETag`, `Location`, `X-Request-Id` and `Idempotent-Replayed` are readable by the page. A client calling from Electron's main process (or Postman) needs none of this.

**Language.** `title`, `detail` and each `message` are in your language (docs/ARCHITECTURE.md §23.5): your own choice (`PATCH /auth/me`), else the company's; before you sign in, the first of `fr` / `en` in `Accept-Language`, else French. English texts are the server's own; French ones are translated by `code`, so `code`, `field` and `params` never change with the language. A field error whose message names values has them in `params`, as data (`"params": {"max": 50}` for `TOO_LONG`, `{"accountNo": "4010"}` for `UNKNOWN_ACCOUNT`, dates as `2027-04-01`); the translated message writes them for your language (`le 1 avril 2027`, `1 234,50 $`).

| Status | Typical `code` | Meaning |
| --- | --- | --- |
| 400 | `BAD_REQUEST`, `COMPANY_REQUIRED`, `INVALID_COMPANY_ID`, `INVALID_PARAMETER` | Malformed JSON / unknown property in a fixed body (login), no company chosen when you have several, bad `X-Company-Id`, bad query parameter (`limit`, `status`, ...) |
| 401 | `UNAUTHENTICATED`, `SESSION_INVALID`, `AUTH_HEADER_INVALID`, `INVALID_CREDENTIALS` | No / bad / expired token, wrong login |
| 403 | `PERMISSION_DENIED`, `COMPANY_ACCESS_DENIED`, `SYSTEM_COMPANY`, `SYSTEM_COMPANY_REQUIRED` | Missing permission (named in `detail`), not a member of that company, a route the SYSTEM company doesn't reach (§4, login), a route only the SYSTEM company reaches (§12b) |
| 404 | `NOT_FOUND` | No such row **in your company** (another company's row is also 404) |
| 409 | `VERSION_CONFLICT`, `RECORD_LOCKED`, `DUPLICATE_VALUE`, `RUN_ALREADY_QUEUED`, `TOO_MANY_PREFERENCES` | Someone changed the row since you read it (`current` has it as it is now); the record can't change in its state (a posted document); concurrent duplicate; a manual run of that schedule is already waiting; 500 preferences already |
| 422 | `VALIDATION_FAILED` (see `errors`: `REQUIRED`, `ALREADY_EXISTS`, `INVALID_REFERENCE`, `DISABLED`, `LOCKED`, `UNKNOWN_LINE`, ...), `INVALID_REFERENCE` | Field problems (`LOCKED`: a field the record's state freezes, see its `_meta.locked`); a reference the pre-checks couldn't see |
| 429 | `LOGIN_RATE_LIMITED` | 5 failed logins for one user from one IP: locked 15 minutes |
| 503 | `DATABASE_BUSY` | Retry |

---

## 3. Health (no token)

| Request | Response |
| --- | --- |
| `GET /health/live` | `200 {"status":"UP"}`: the process runs |
| `GET /health/ready` | `200 {"status":"UP","checks":{"database":"UP"}}`, or `503` with `DOWN` |

---

## 4. Authentication

### `POST /auth/login` (no Authorization header)

```json
{ "userNo": "U1", "password": "your password" }
```

`userNo` is case-insensitive. Response `200` (also `Cache-Control: no-store`):

```json
{
  "token": "Qm9...43 characters",
  "expiresAt": "2026-11-29T15:00:00Z",
  "idleTimeoutSeconds": 28800,
  "user": { "id": 1, "userNo": "U1", "name": "Admin", "language": null },
  "companies": [ { "id": 2, "code": "LCS", "description": null, "isSystem": false } ],
  "defaultCompanyId": 2,
  "language": "fr"
}
```

- The token is shown only here. A session ends after 8 h without use, after 7 days in any case, at logout, or when the password changes.
- `defaultCompanyId` is `null` when you belong to several companies and have no default: then every company-scoped request needs `X-Company-Id`. Without a default, your only working company is it; the SYSTEM company only if it is your only one.
- `isSystem` marks the **SYSTEM company** (id 1). It has no books: a request there reaches only sign-in and your own settings (`/auth/*`), users and access (`/access/*`), companies (`/system/*`, §12b), the install-wide schedules (`/scheduler/*`), `/meta` and `/home`; any other route answers `403 SYSTEM_COMPANY`, and there you hold only those modules' permissions, so `/meta` shows nothing else. Its members are the install administrators. Don't offer it as a working company: show it apart, for administration.
- A company where the user is an enabled store account (§13h) also has `"storeAccount": { "siteId": 10 }`, the store it belongs to; the key is absent otherwise. Offer the POS only there, on a workstation of that store. A hint: `POST /pos/sign-in` still checks. `GET /auth/session` and the `company` of `GET /auth/me` have it too.
- Wrong user number and wrong password give the same `401 INVALID_CREDENTIALS`.
- `language` is what the server will answer in for the default company: your own choice (`user.language`), else that company's default.

### `GET /auth/session`

For a client that kept its token across a restart ("Stay signed in"): the `POST /auth/login` answer without `token`, computed now. Any company is fine (no `X-Company-Id` needed).

```json
{
  "expiresAt": "2026-11-29T15:00:00Z",
  "idleTimeoutSeconds": 28800,
  "user": { "id": 1, "userNo": "U1", "name": "Admin", "language": null },
  "companies": [ { "id": 2, "code": "LCS", "description": null, "isSystem": false } ],
  "defaultCompanyId": 2,
  "language": "fr"
}
```

- Same fields and shapes as the login's. `expiresAt` is the session's, unchanged since the login (but for a till's, below); like any request, this one counts as use for the idle timeout.
- **A store account's session on a till** (§13i) has `idleTimeoutSeconds` null: it never idles out, and `expiresAt` is when the store password will next be asked for. This route and `POST /auth/logout` are the only ones it may call without its `X-Device-Key`.
- `companies` is the list as it is now: a company added since the sign-in (§12b) shows without signing in again.
- An ended session is `401 SESSION_INVALID`, no token `401 UNAUTHENTICATED`: show the sign-in form and drop the kept token.

### `GET /auth/me`

Who you are in the request's company and what you may do there:

```json
{
  "user": { "id": 1, "userNo": "U1", "name": "Admin" },
  "company": { "id": 1, "code": "LCS", "description": null },
  "permissions": [ "masterdata.product.create", "masterdata.product.delete", "..." ],
  "language": "fr",
  "timeZone": "America/Toronto",
  "today": "2026-12-05",
  "workDate": null
}
```

- `timeZone`: show every timestamp of the API (UTC instants) in this zone: your own (`user.timeZone`), else the company's.
- `today`: the company's day, in the company's zone (not yours, not UTC's).
- `workDate`: this session's work date, or `null` when it follows `today`. New documents and date parameters with `"default": "workDate"` start at `workDate ?? today`; show a banner while one is set.

### `PATCH /auth/me`

Any of these, at least one; all are checked before any is saved. Answers like `GET /auth/me`, with what is now in effect.

- `"language": "en"` (or `"fr"`): the language the server answers you in, in every company; `null` goes back to each company's default. Another language is `422 INVALID_VALUE`.
- `"timeZone": "America/Vancouver"`: the zone moments are shown to you in, in every company (PDF "printed at", export timestamps); `null` goes back to each company's. An IANA region, spelled exactly; an offset (`-05:00`), `EST` or a misspelling is `422 UNKNOWN_TIME_ZONE`.
- `"workDate": "2026-11-30"`: this session's work date, the date new documents and posting dialogs start at; `null` goes back to today. It ends at logout and doesn't affect your other sessions. Not a date: `422 INVALID_VALUE`. It never lets you post into a closed period.

Anything else in the body is `422 UNKNOWN_FIELD`; an empty body is `422 REQUIRED`.

### `POST /auth/me/password`

Change your own password. Signed in is enough (no company needed).

```http
POST /auth/me/password
{ "currentPassword": "the one you have", "newPassword": "8 to 256 characters" }
204
```

- This session stays open; your **other** sessions end (other machines, other browsers).
- A wrong `currentPassword` is `422 currentPassword: WRONG_PASSWORD`, not `401`: the session is still fine. Wrong guesses count like failed logins: after 5 in 15 minutes, `429 LOGIN_RATE_LIMITED` (even with the right one), so a session left open can't be used to guess your password.
- `newPassword` the same as the current one: `422 SAME_PASSWORD`; too short or too long: `422 INVALID_LENGTH`. Any other field: `422 UNKNOWN_FIELD`.
- `409 PASSWORD_CHANGED`: an administrator set your password meanwhile; try again with the new one.
- Audited as `PASSWORD_CHANGED` on your user, with you as the actor, never the password.

An administrator sets someone else's password with `POST /access/users/{id}/password` (§12).

### `GET /auth/me/preferences`, `PUT` / `DELETE /auth/me/preferences/{key}`

Your own preferences: JSON values under keys the client chooses (layout choices: list columns, sort, filter views, menu). Signed in is enough; they are yours in every company, so `X-Company-Id` is ignored (docs/ARCHITECTURE.md §27).

```json
GET /auth/me/preferences
200 { "items": [ { "key": "shell.menuPinned", "value": false, "updatedAt": "2026-11-27T18:04:11Z" } ] }

PUT /auth/me/preferences/list.product
{ "value": { "columns": [ { "key": "name", "width": 240 } ], "pageSize": 50 } }
200 { "key": "list.product", "value": { ... }, "updatedAt": "2026-11-27T18:04:11Z" }

DELETE /auth/me/preferences/list.product
204
```

- `GET` with none is `200 { "items": [] }`, never `404`. Items come sorted by key.
- `PUT` creates or replaces; the last write wins (no `version`). `value` is any JSON value but `null` (`DELETE` removes one): missing or `null` is `422 value: REQUIRED`, any other field `UNKNOWN_FIELD`. A value comes back as sent; numbers are kept by value (`1.50` comes back `1.5`).
- `DELETE` is `204`, also for a key you don't have.
- Keys match `^[A-Za-z0-9._:@-]{1,100}$` and are case-sensitive (`422 key: INVALID_FORMAT`). A value is at most 64 KB written as JSON (`422 value: VALUE_TOO_LARGE`, `params.max`). At most 500 keys: one more is `409 TOO_MANY_PREFERENCES`.

### `POST /auth/logout`

`204`. Ends this session only (others stay valid), and the POS sessions opened under it (§13i). Doesn't need a company. Logging out twice: the second gets `401`.

### With a POS session's token

A POS session (§13i) uses these routes too, from its own computer (`X-Device-Key`): `/auth/logout` ends that POS session only, `GET /auth/session` answers with its own `expiresAt` and the POS `idleTimeoutSeconds` (1800) (who is signed in: `GET /pos/session`), `GET /auth/me` lists the account's permissions plus the employee's `pos.*` ones. `POST /auth/me/password` is `403 POS_SESSION`: change the password with the account's own session.

---

## 5. Entity routes (products, product categories, product barcodes, currencies, units of measure, customers, sites, locations, product sites)

Every entity exposed generically gets the same seven routes. `{base}` is `/masterdata/products` or `/masterdata/product-categories`.

| Method | Path | Body | Permission | Success |
| --- | --- | --- | --- | --- |
| `QUERY` | `{base}` | search spec (§6), may be empty | `.read` | `200 { "data": [rows], "page": {limit, offset, hasMore} }` |
| `GET` | `{base}/new` | – | `.create` | `200` a blank row for a create form: every field at its default (or `null`), `"_meta": {"new": true}` |
| `GET` | `{base}/{id}` | – | `.read` | `200 row` (with `_meta`) |
| `POST` | `{base}` | the new row's fields | `.create` | `201 row`, `Location: {base}/{id}` |
| `PATCH` | `{base}/{id}` | `version` + only the fields to change | `.update` | `200 row` |
| `DELETE` | `{base}/{id}?version=N` | – | `.delete` | `204` |
| `GET` | `{base}/{id}/history?limit=&offset=` | – | `.read` + `audit.history.read` | `200 { "data": [entry], "page": {limit, offset, hasMore} }`, newest first |

Permissions are `masterdata.product.read|create|update|delete` and `masterdata.productCategory.read|create|update|delete`.

`QUERY` is a real HTTP method (a GET with a body). In Postman, click the method dropdown and **type** `QUERY`.

**What you may do with one record.** `GET {base}/{id}` and the answers of `POST` / `PATCH` carry `_meta` (lists don't):

```json
"_meta": { "can": { "update": true, "delete": false, "print": false }, "locked": ["accountType", "isHeading"],
           "actions": [{ "name": "reverse", "confirm": "Contrepasser l'écriture JE00000012 ?" }] }
```

`can`: your permission **and** the record's state (an account is never deleted). `can.print`: this record prints now (`GET {base}/{id}/pdf`), always false on a resource that doesn't print; a price change's shelf labels only once it is approved. `locked`: fields this record's state freezes (`"*"`: all): an account with postings keeps its type, a heading with sub-accounts stays one. `actions`: the actions of the resource (listed in `/meta`, §11) you may run on this record now, each with its confirmation question already worded for it (`null`: none). The server still checks everything when you write.

**Documents** (a header and its lines, e.g. an order with lines and payments) use the same routes plus `POST {base}/calculate` and `POST {base}/{id}/calculate`, and are read and written **whole**:

```json
PATCH /sales/orders/12
{ "version": 3, "customer": "ACME",
  "lines": [ { "id": 31, "quantity": "4" },                         // line 31: only quantity changes
             { "productId": 9, "quantity": "1", "unitPrice": "2.50" } ] }  // no id: a new line
```

- `GET {base}/{id}` returns the header with each collection's lines under its name (`"lines": [...]`, each line with its `id` and `_refs`).
- In a collection you send, a line with an `id` is updated (only the fields sent), one without is added, a stored line you leave out is **removed**. A collection you don't send keeps its lines. Amounts and totals the server computes (`lineAmount`, `total`...) are never sent: they come back computed (`READ_ONLY` if sent).
- One `version` for the whole document: changing only a line still bumps it. Errors point at the line: `lines[1].quantity`; an `id` that isn't a line of this document is `lines[0].id: UNKNOWN_LINE`.
- `POST .../calculate` takes the same body (on `/{id}/calculate`: the changes to the stored document, possibly none) and answers `{ "document": {...recalculated}, "warnings": [...], "errors": [...] }` without saving anything: call it while the user edits, for live totals.
- A document's history has one entry per save; line changes are under the collection's name (`added`, `changed` by line id, `removed`).

**New records.** `GET {base}/new` gives the starting values of a create form: `isEnabled: true`, a new product's `currencyId` in the company's currency, a new account's `manualPosting: true`... It saves nothing; `POST` does.

**Disabled and deleted.** A record with `isEnabled` can be disabled (`isEnabled: false`) and enabled again; a deleted one is gone for good.

| | Disabled | Deleted |
| --- | --- | --- |
| Lists and `QUERY` | shown (filter on `isEnabled`) | gone |
| Pickers and lookups | left out: `/meta` gives the resource's `enabledField`, and every `lookup.where` already asks for it to be `true` | gone |
| Newly chosen on a row (a create, or a changed reference) | `422 DISABLED` | `422 INVALID_REFERENCE` |
| Already on a row or a posted document | still valid, named in `_refs` with `"disabled": true` | named in `_refs` with `"deleted": true` |
| Its code or number | still taken | free again |

Some resources refuse a disabled record in more places, under their own code (`ACCOUNT_DISABLED` at posting, `SALES_STAFF_DISABLED`, a disabled reason code on every save): those are listed with the resource.

### Fields

Server-managed on every row (returned, never accepted in a body: sending one gives `READ_ONLY`):
`id`, `version`, `createdAt`, `createdBy`, `updatedAt`, `updatedBy`, `deletedAt`. The company is never shown or accepted.

**Product category**

| Field | Type | Create | Rules |
| --- | --- | --- | --- |
| `code` | string | required | max 50, unique in the company |
| `description` | string | required | max 255 |
| `isEnabled` | boolean | optional (default `true`) | |

**Currency** (`/masterdata/currencies`, the request's company's own)

| Field | Type | Create | Rules |
| --- | --- | --- | --- |
| `code` | string | required | an ISO 4217 code with a minor unit (`CAD`, `USD`, `EUR`; not `XAU`), upper case, unique, can't change once created |
| `name` | string | required | max 100 |
| `isEnabled` | boolean | optional (default `true`) | |

**Unit of measure** (`/masterdata/units-of-measure`, the request's company's own)

| Field | Type | Create | Rules |
| --- | --- | --- | --- |
| `code` | string | required | 1 to 10 upper case letters and digits, starting with a letter (`UN`, `BOX`, `M2`), unique; can be corrected |
| `description` | string | required | max 255 |
| `decimals` | integer | optional (default `0`) | 0 to 4: the decimals a quantity in this unit may have (0 for a piece or a bundle, 2 for a board foot, 3 for a kilogram). Sales lines (cart and invoices) refuse more (`TOO_MANY_DECIMALS`, `params: {scale, code}`). Units made before 2026-12-18 have 4 |
| `isEnabled` | boolean | optional (default `true`) | |

Currencies and units have no `DELETE` (`404`): disable them (`isEnabled: false`) instead. Their permissions are `masterdata.currency.*` and `masterdata.unitOfMeasure.*` (`read`, `create`, `update`); since the lists are shared, a change made in one company shows in all of them.

**Customer** (`/masterdata/customers`)

| Field | Type | Create | Rules |
| --- | --- | --- | --- |
| `customerNo` | string | optional | left out: the next number of the company's series (`CA000123` by default; change it under `/numbering`, document type `masterdata.customer`). Typed in: kept, max 20, no leading or trailing spaces. Unique among the company's live customers (a deleted customer's number may be used again); can't change once created |
| `name` | string | required | max 100 |
| `contactName` | string | optional | max 100 |
| `email` | string | optional | `name@domain.tld`, max 254 |
| `phone` | string | optional | digits, spaces, `+ ( ) - .`, optionally `ext. 12`; max 30 |
| `addressLine1`, `addressLine2` | string | optional | max 100 each |
| `city` | string | optional | max 50 |
| `provinceCode` | string | optional | 1 to 3 upper case letters or digits (`QC`); in Canada one of the 13 provinces and territories (`UNKNOWN_PROVINCE`) |
| `postalCode` | string | optional | max 20; in Canada written `A1A 1A1` (`INVALID_FORMAT`) |
| `countryCode` | string | required | ISO 3166-1 alpha-2 (`CA`, `US`); `GET /new` gives `CA` |
| `currencyId` | integer | required | an existing currency; `GET /new` gives the company's base currency |
| `language` | string | optional | `fr` or `en`; null: the company's default language |
| `creditLimit` | decimal | optional | ≥ 0, 2 decimals, in the company's base currency; null: the customer doesn't buy on account (a back-office invoice is refused, §13 "Posting"); 0: an account with no credit |
| `paymentDays` | integer | optional | 0 to 365: payment terms in net days, an invoice's due date; null: the sales setup's `defaultPaymentDays` |
| `notes` | string | optional | max 2000 |
| `isEnabled` | boolean | optional (default `true`) | |

The address is checked as a whole: changing only `provinceCode` is checked against the stored `countryCode`. Permissions: `masterdata.customer.{read,create,update,delete}`.

**Site** (`/inventory/sites`): a store or a warehouse

| Field | Type | Create | Rules |
| --- | --- | --- | --- |
| `code` | string | required | max 20, no leading or trailing spaces, unique among the company's live sites; can't change once created |
| `name` | string | required | max 100 |
| `kind` | string | required | `STORE` or `WAREHOUSE`; `GET /new` gives `STORE` |
| `addressLine1`, `addressLine2`, `city`, `provinceCode`, `postalCode`, `countryCode` | string | `countryCode` required | as a customer's address (`GET /new` gives `CA`); where the site's sales are taxed |
| `defaultLocationId` | integer | optional | an **enabled location of this site** (`LOCATION_OF_ANOTHER_SITE`, `LOCATION_DISABLED`), so it is set once the site has locations: where a sale or receipt goes when its line names no location |
| `isEnabled` | boolean | optional (default `true`) | |

A site with live locations, or that a product is replenished at or from (a product site, below), can't be deleted (`409 RECORD_LOCKED`; delete those first, or disable the site). Its page lists its locations. Permissions: `inventory.site.{read,create,update,delete}`.

**Location** (`/inventory/locations`): a place in a site where stock lives

| Field | Type | Create | Rules |
| --- | --- | --- | --- |
| `code` | string | required | max 20, unique among the **company's** live locations (not only the site's), so a code alone names a place; can't change once created |
| `name` | string | required | max 100 |
| `siteId` | integer | required | a live site of your company (`site.code` in filters and sorts); can't change once created |
| `purpose` | string | required | `STOCK`, `DISPLAY` (floor models), `DEFECTIVE`, `RECEIVING`; `GET /new` gives `STOCK` |
| `isSellable` | boolean | optional | counts in the site's availability. Left out: `true` for `STOCK` and `DISPLAY`, `false` otherwise. Never `true` for `DEFECTIVE` or `RECEIVING` (`PURPOSE_NOT_SELLABLE`, also when only `purpose` changes) |
| `negativePolicy` | string | optional | `ALLOW`, `WARN`, `BLOCK` stock below zero here; null: the company's policy. Left out on a `DEFECTIVE` location: `BLOCK` |
| `isEnabled` | boolean | optional (default `true`) | a site's default location can't be disabled (`DEFAULT_LOCATION`) |

A site's default location can't be deleted either (`409 RECORD_LOCKED`): point the site elsewhere first. Nor can a location where stock has moved: disable it instead. Permissions: `inventory.location.{read,create,update,delete}`.

**Product barcode** (`/masterdata/product-barcodes`, permissions `masterdata.productBarcode.*`): `productId` and `barcode` (both create-only), `unitOfMeasureId` (the unit a scan is in: the product's stock unit or a sellable one of its `units`, else `NOT_A_PRODUCT_UNIT` / `NOT_SELLABLE`; null: the product's sales unit), `quantity` (how many of that unit one scan stands for, default 1: a case's barcode with 6, a bundle's own barcode in `BDL` with 1), `isPrimary`. 8, 12, 13 or 14 digits must be a GTIN with a valid check digit (`INVALID_CHECK_DIGIT`); other printable codes are accepted. A barcode belongs to one product: `BARCODE_IN_USE` (`productNo`), the 12-digit UPC-A and its 13-digit form counting as one. A product's first barcode is primary; making another primary takes the flag from it; un-setting the primary is `PRIMARY_REQUIRED`; deleting it passes the flag to the oldest one left. Shelf labels print the primary barcode.

**Scanning**: `GET /masterdata/products/lookup?code=0036000291452` (`masterdata.product.read`) answers `{"productId", "productNo", "name", "isEnabled", "quantity", "unitOfMeasureId", "barcode"}` for a barcode (either form of a GTIN), else for a product number (`barcode` null, `quantity` 1); `unitOfMeasureId` is the barcode's unit, else the product's sales unit; `404 NOT_FOUND` when nothing matches.

**Product site** (`/inventory/product-sites`): how a product is replenished at one site, and its lead time there. What the ETA of an unavailable product reads; a product with no row at a site has no lead time there.

| Field | Type | Create | Rules |
| --- | --- | --- | --- |
| `productId` | integer | required | an `INVENTORY` product of your company (`NOT_AN_INVENTORY_PRODUCT`); can't change once created |
| `siteId` | integer | required | a live site of your company; one live row per product and site (`PRODUCT_SITE_EXISTS`; a deleted row frees the pair); can't change once created |
| `replenishment` | string | optional (default `PURCHASE`) | `PURCHASE` (bought from a vendor) or `TRANSFER` (brought from another site) |
| `replenishedFromSiteId` | integer | for a transfer | the site a `TRANSFER` comes from (`REQUIRED`), never the site itself (`SAME_SITE`), never closing a loop such as the warehouse from the store and the store from the warehouse (`REPLENISHMENT_CYCLE`). A `PURCHASE` has none (`NOT_A_TRANSFER`): to switch to a purchase, send `"replenishedFromSiteId": null` in the same PATCH |
| `leadTimeDays` | integer | optional | 0 to 3650: the vendor's delay for a purchase, the trip for a transfer |
| `expectedRestockDate` | date | optional | the restock date you were told for this site; ignored once past |

Filter by `product.productNo`, `site.code`, `replenishedFromSite.code`. Permissions: `inventory.productSite.{read,create,update,delete}`.

**Product** (a document since 2026-12-18, see **Documents** above: its `units` are read and written with it, and `POST {base}[/{id}]/calculate` is offered)

| Field | Type | Create | Rules |
| --- | --- | --- | --- |
| `productNo` | string | required | max 50, unique in the company |
| `name` | string | required | max 255 |
| `unitAmount` | decimal | required | ≥ 0, 4 decimals stored, per one of the price unit. Set on create only: later prices come from price changes (§13d) |
| `productCategoryId` | integer | required | a live category of **your** company |
| `unitOfMeasureId` | integer | required | the stock unit: what inventory counts and costs in, and what every unit converts to (`unitOfMeasure.code` in filters and sorts). Can't change once the product has moved stock (`LOCKED`, and in `_meta.locked`); before that, a sales or price unit that was the stock unit follows it |
| `salesUnitId` | integer | optional (default the stock unit) | what a search or a barcode without a unit puts on a sales line: the stock unit or a sellable row of `units` (`NOT_A_PRODUCT_UNIT`, `NOT_SELLABLE`) |
| `priceUnitId` | integer | optional (default the stock unit) | what `unitAmount` and every dated price is per one of: the stock unit or a row of `units` (`NOT_A_PRODUCT_UNIT`). Chosen on create, then fixed (`LOCKED`, always in `_meta.locked`) |
| `units` | lines | optional | the product's other units, below |
| `currencyId` | integer | required | an existing currency (`currency.code` in filters and sorts) |
| `taxCategoryCode` | string | optional (default `STANDARD`) | an enabled tax category: `STANDARD`, `ZERO_RATED`, `EXEMPT` (`UNKNOWN_TAX_CATEGORY` otherwise); what its sales lines start from |
| `type` | string | optional (default `INVENTORY`) | `INVENTORY` (has stock), `NON_INVENTORY`, `SERVICE`; can't change once the product has moved stock (`LOCKED`, and `type` in `_meta.locked`) |
| `costingMethod` | string | optional (default `AVERAGE`) | `AVERAGE` only for now |
| `unitCost` | decimal | optional | ≥ 0, 6 decimals, base currency: the fallback cost of a sale where the product never had stock; null: none |
| `isEnabled` | boolean | optional (default `true`) | |

A product that has moved stock, or that has a product site, can't be deleted (`409 RECORD_LOCKED`, and `_meta.can.delete` false): disable it instead.

**Product units** (`units` on a product, ARCHITECTURE §33.17): each line is another unit and its conversion to the stock unit, as a ratio: `unitQuantity` of this unit = `stockQuantity` of the stock unit. A 2x4x8 stocked by the piece is `16 FBM = 3 UN`, a bundle `1 BDL = 294 UN`.

| Field | Type | Rules |
| --- | --- | --- |
| `unitOfMeasureId` | integer | required, set when the line is added (remove the line instead); never the stock unit (`STOCK_UNIT`), each unit once (`DUPLICATE_UNIT`) |
| `unitQuantity`, `stockQuantity` | decimal | required, above 0, 4 decimals |
| `isSellable` | boolean | optional (default `true`): offered on sales lines and barcodes |
| `isPurchasable` | boolean | optional (default `true`): offered on purchase lines, once purchasing exists |

A line the sales unit, the price unit or a barcode is in can't be removed or made unsellable (`NOT_A_PRODUCT_UNIT` / `NOT_SELLABLE` on the default, `UNIT_IN_USE` with `barcode` on `units`). Lines on documents keep the conversion they were made with, so changing or removing a line never changes a document. A price in another unit than the price unit is converted and rounded to the cent once: at 0.85 / FBM, a piece of that 2x4x8 is 0.85 x 16 / 3 = 4.53.

```http
POST /masterdata/products
{ "productNo": "2X4X8", "name": "2x4x8 SPF", "unitAmount": "0.85", "currencyId": 1, "productCategoryId": 3,
  "unitOfMeasureId": 11, "priceUnitId": 12,
  "units": [{ "unitOfMeasureId": 12, "unitQuantity": "16", "stockQuantity": "3" },
            { "unitOfMeasureId": 13, "unitQuantity": "1", "stockQuantity": "294", "isSellable": false }] }
```

### Create

```http
POST /masterdata/products
{ "productNo": "P-001", "name": "Hex bolt M8", "unitAmount": "0.25",
  "unitOfMeasureId": 1, "currencyId": 1, "productCategoryId": 1 }
```

Returns `201` with the full row (`version: 0`, `createdBy` = you, ...).

### Update: send the version you last read

```http
PATCH /masterdata/products/7
{ "version": 0, "name": "Hex bolt M8 zinc" }
```

Returns the updated row with `version: 1`. Send that `1` next time. If someone (or you, in another tab) saved in between, you get `409 VERSION_CONFLICT` with `current`, the row as it is now (`_refs` and `_meta` included): show what changed, reapply on top of `current.version`, retry. A stale `DELETE` answers the same way. `version` missing: `422` with `version: REQUIRED`. Only send the fields you change; `productNo` and `code` may be changed (still unique).

### Delete (soft)

```http
DELETE /masterdata/products/7?version=1
```

`204`. The row disappears from `GET` and `QUERY` but stays in the table (its history too); its `productNo` is free again. A disabled product (`isEnabled: false`) keeps its number.

### History: who changed what

```http
GET /masterdata/products/7/history?limit=50&offset=0
```

Every create, update and delete is recorded in the audit trail, in the same transaction as the change. The history lists a record's entries **newest first**:

```json
{ "data": [
    { "id": 42, "action": "UPDATED", "occurredAt": "2026-11-24T15:04:05Z",
      "user": { "id": 1, "userNo": "U1", "name": "Jane Roy" }, "requestId": "c4ff5f85-...",
      "changes": { "name": { "old": "Hex bolt M8", "new": "Hex bolt M8 zinc" } },
      "actionLabel": "Modification", "labels": { "name": "Description" } },
    { "id": 17, "action": "CREATED", ..., "changes": { "productNo": { "old": null, "new": "P-001" }, ... } } ],
  "page": { "limit": 50, "offset": 0 } }
```

- Needs the record's `.read` permission **and** `audit.history.read` (`ADMINISTRATOR` has both); without it, `403 PERMISSION_DENIED`.
- `changes` lists only the fields whose value really changed (`"0.25"` resent as `"0.2500"` is not a change); a `PATCH` that changes nothing adds no entry. `DELETED` carries no changes. Decimals and dates are strings.
- A field you may not read shows as `{ "masked": true }`: you see **that** it changed, not to what.
- `actionLabel` and `labels` (each changed field's label) are in your language, for showing the history as is (generic entity routes; the hand-written histories of schedules, series, periods and journal entries don't have them yet).
- Only your company's entries are shown. A deleted record keeps its history (its `GET` is `404`, its history is not).
- `limit` 1 to 200 (default 50); a bad value is `400 INVALID_PARAMETER`.

---

## 6. Searching: the `QUERY` body

All parts optional; an empty body means "first 50 rows, by id".

```json
{
  "where": {
    "and": [
      { "field": "name", "op": "contains", "value": "bolt" },
      { "field": "unitAmount", "op": "lessThan", "value": "1.00" },
      { "not": { "field": "category.code", "op": "equals", "value": "OLD" } }
    ]
  },
  "sort": [ { "field": "category.code", "dir": "asc" }, { "field": "name", "dir": "desc" } ],
  "page": { "limit": 20, "offset": 0 },
  "search": "bolt"
}
```

**Quick search**: `"search": "text"` (at most 100 characters, blank means none) finds rows whose title **starts with** the text or whose subtitle **contains** it, case-insensitive, on top of `where`. For products: number starts with, or name contains; categories: code / description; accounts: number / name. A resource whose `/meta` says `"searchable": false` answers `422 NOT_SEARCHABLE`.

**Filter nodes** (nest up to 4 levels, at most 20 conditions):
`{ "and": [ ... ] }`, `{ "or": [ ... ] }`, `{ "not": { ... } }`, or a condition `{ "field", "op", "value" }`.

**Operators**

| `op` | Value | For |
| --- | --- | --- |
| `equals`, `notEquals` | scalar | all types |
| `greaterThan`, `greaterThanOrEquals`, `lessThan`, `lessThanOrEquals` | scalar | numbers, decimals, dates/times, ids |
| `in` | array, 1 to 100 values | all but booleans |
| `contains`, `startsWith` | string, case-insensitive; `%` and `_` are literal | strings |
| `like` | pattern, case-insensitive: `*` any run of characters, `?` exactly one, `\` takes the next character literally (`\*`, `\?`, `\\`); everything else literal, `%` and `_` included. Empty, not a string, or ending with a lone `\`: `INVALID_VALUE` | strings |
| `isNull` | `true` / `false` | all types |

**What you may filter / sort on**

| Entity | Filter | Sort |
| --- | --- | --- |
| Product | `id`, `productNo`, `name`, `unitAmount`, `productCategoryId`, `isEnabled` | `id`, `productNo`, `name`, `unitAmount` |
| Category | `id`, `code`, `description`, `isEnabled` | `id`, `code`, `description` |

Through **relations** (one hop is enough today, two allowed): `category.code`, `category.description` (products), and on both entities `createdByUser.userNo`, `createdByUser.name`, `updatedByUser.userNo`, `updatedByUser.name`. Example: `{ "field": "createdByUser.userNo", "op": "equals", "value": "U1" }`.

**Sort**: at most 3 keys, `dir` `asc` (default) or `desc`; ties are always broken by `id`. Without `sort`, the resource's own order (its `/meta` `defaultSort`: products by number, accounts by number, journal entries newest first...), else by `id`.
**Page**: `limit` 1–200 (default 50), `offset` ≥ 0. The response echoes them, with `hasMore`: `true` when another page follows (the server reads one row more than asked). There is no total count.

**Names of referenced records**: each row has `_refs`, the title (and subtitle) of every record it points at that you may read, so a list can show names instead of ids:

```json
{ "id": 1, "productNo": "P-001", "productCategoryId": 1, "...": "...",
  "_refs": { "productCategoryId": { "id": 1, "title": "HW", "subtitle": "Hardware" } } }
```

A deleted record still has its name, with `"deleted": true`; a disabled one is named too, with `"disabled": true`. A reference you can't read (no read permission on its resource) isn't named, and a row with no nameable reference has no `_refs`. `GET {base}/{id}` and the answers of `POST` / `PATCH` carry `_refs` too.

Errors in the body are `422` with per-path codes, e.g. `UNKNOWN_FIELD`, `NOT_FILTERABLE`, `NOT_SORTABLE`, `UNKNOWN_OPERATOR`, `INVALID_VALUE`, `TOO_DEEP`, `TOO_MANY_CONDITIONS`.

**Count**: `QUERY {base}/count` with the list's own body (`where`, `search`; `sort` and `page` are ignored) answers how many rows the list would show: `{"count": 42, "more": false}`. Same permission and errors as the list. It stops at 10,000: `{"count": 10000, "more": true}` means at least that many (show "10 000+"). Use it for a filtered list's header or a Navigate line's count.

**Export**: `QUERY {base}/export?format=csv`, `?format=xlsx` or `?format=pdf`, with the list's own body (`where`, `sort`, `search`; `page` is ignored: every matching row) and `columns`, the field names to export in that order (at most 100; default: the list's `listColumns`). Same permission as the list. The answer is the file: `Content-Disposition: attachment; filename="..."` (also `filename*` in UTF-8, e.g. `Produits 2026-12-03.xlsx`), exposed to the browser by CORS.
- Headers are the fields' labels, values as a list shows them, in your language: a reference is its record's title (`HW`, not `1`), an enum value its label. Timestamps are in your time zone (`GET /auth/me` `timeZone`), which the header names: `Créé le (America/Toronto)`.
- `xlsx`: one sheet, numbers, dates and booleans as real cells (decimals at their scale, money with thousands grouping), a frozen bold header with filters. Opens right in any Excel, whatever its language.
- `csv`: RFC 4180 (comma, CRLF, `"` doubled), UTF-8 with a BOM, numbers with a dot, dates `YYYY-MM-DD`, booleans `Oui` / `Non` (`Yes` / `No`). For other tools: a French Excel splits on `;`, so prefer `xlsx` for Excel. A text starting with `=`, `+`, `-` or `@` gets a leading `'`, so no spreadsheet runs it as a formula.
- `pdf`: the list as a page to read or send, in your language: the company's name, the list's name, the search typed, whether it is filtered and the row count, then the table (header repeated on each page, landscape when the columns need it) and "printed at ... by ..." and "Page X de Y" on every page. At most 5,000 rows (`422 TOO_MANY_ROWS` on `format`: take the xlsx); `503 PDF_UNAVAILABLE` when the PDF service is down.
- At most 50,000 rows: more is `422 TOO_MANY_ROWS` (`params.max`); filter first. `format` missing or unknown: `422 INVALID_VALUE` on `format`; an unknown column: `UNKNOWN_FIELD` on `columns[i]`.

---

## 7. Scheduler

Recurring jobs ("every 15 minutes", "daily at 07:00", "first Monday of the month"). **Job types** are code: each module registers what it can run (`GET /scheduler/job-types`). **Schedules** are rows of `scheduled_jobs` saying which job runs when, for which company, with which parameters. The server re-reads them every poll (`scheduler.pollInterval`, 5 s), so a change applies without a restart, also when made with plain SQL.

Schedules (`{path}` = `/scheduler/schedules`) are the **request company's**: they run in that company. In the **SYSTEM company** (§4, login) they are the **install-wide** ones, which run outside any working company: the server's own housekeeping. The company is the request's (`X-Company-Id`): a body never names it.

| Method | Path | Body | Permission | Returns |
| --- | --- | --- | --- | --- |
| `GET` | `/scheduler/job-types` | – | `.read` | `200 [jobType]`: those the request's company may schedule (`COMPANY` and `ANY`; `SYSTEM` and `ANY` in the SYSTEM company) |
| `QUERY` | `{path}` | a search (§6) | read | `200 { "data": [schedule], "page": {...} }` |
| `GET` | `{path}/new` | – | read | `200` a new schedule's values |
| `POST` | `{path}` | the schedule's fields | manage | `201 schedule`, `Location` |
| `GET` | `{path}/{id}` | – | read | `200 schedule` |
| `PATCH` | `{path}/{id}` | `version` + only the fields to change | manage | `200 schedule` |
| `DELETE` | `{path}/{id}?version=N` | – | manage | `204` |
| `GET` | `{path}/{id}/history?limit=&offset=` | – | read + `audit.history.read` | `200 { "data": [entry], "page": {...} }`, newest first (§5) |
| `GET` | `{path}/{id}/preview?count=10` | – | read | `200 preview` |
| `POST` | `{path}/{id}/run-now` | none, `{}` or `{ "parameters": {...} }` | run | `200 schedule`; the run is in its runs |
| `POST` | `/scheduler/preview` | `scheduleType`, `cronExpression` / `interval`, `timeZone`, `startAt`, `endAt`, `count` | `.manage` | `200 preview` (nothing saved) |
| `QUERY` | `/scheduler/runs` | a search (§6) | `.read` | `200 { "data": [run], "page": {...} }`, newest first |
| `GET` | `/scheduler/runs/{id}` | – | `.read` | `200 run` |

Permissions: read / manage / run are `scheduler.schedule.read`, `scheduler.schedule.manage`, `scheduler.schedule.run` (`.read` above), held in **the request's company** (in the SYSTEM company for the install-wide ones); another company's schedule, the SYSTEM company's included, is `404`. Lists default to `limit` 50 (max 500).

**For the generic screens** (§11, docs/ARCHITECTURE.md §23): the resources `schedule` and `scheduleRun`, in the menu group `system.scheduling`: generic list, filters, record page and history.

- `jobKey` is an `enum` whose `values` are every job type, each with its name (show those names; a job type's `description` stays English). Offer only those `GET /scheduler/job-types` lists: the others are refused (`NOT_ALLOWED_FOR_JOB`). A key that is no longer on this server (a schedule made by an older one) is still read as it is, and is missing from `values`. Set on create only.
- `cronExpression` and `interval` carry `visibleWhen` (§11): each is shown only for its `scheduleType`.
- `parameters` (and a run's `parametersOverride`) is of type `json`: a JSON object, edited as such. The job type checks it on save (`parameters.days: INVALID_TYPE`).
- The record page has five sections, the schedule's runs (a layout collection whose `source` is `scheduleRun`, by `scheduleId`), and a custom tab `preview` the client draws from `GET {path}/{id}/preview` (its texts: `nextRuns`, `at`, `local`, `none`).
- A schedule's `_meta.actions` offers **`runNow`** (with a confirmation naming the schedule, and an optional `parameters` object) to holders of run, when its job type is on this server and you hold the job's own permission. `_meta.can.update` and `.delete` are false without the job's permission.
- A run is read only. Its `errorDetail` field is there only for holders of `scheduler.schedule.manage`.

A job type may also name a **permission of its own** (`permission` in `GET /scheduler/job-types`). Creating, changing, deleting or running a schedule of that job then needs it too. Scheduled runs act as the `SYSTEM` user with every permission, so this check is what stops anyone from scheduling work they could not do themselves.

### Schedule fields

| Field | Type | Create | Rules |
| --- | --- | --- | --- |
| `name` | string | required | max 100, unique in the company (or among install-wide schedules) |
| `description` | string | optional | max 255 |
| `jobKey` | string | required | a key from `GET /scheduler/job-types` whose `scope` allows this path's (`UNKNOWN_JOB`, `NOT_ALLOWED_FOR_JOB`); cannot be changed afterwards (`READ_ONLY`) |
| `scheduleType` | `CRON` \| `INTERVAL` | required, unless the job type has a default schedule | left out with `cronExpression` and `interval`, the job type's `defaultSchedule` gives all three and the `timeZone` |
| `cronExpression` | string | for `CRON` | see below; must be empty (`null`) for `INTERVAL` |
| `interval` | ISO-8601 duration | for `INTERVAL` | `PT1M` to `P366D`, e.g. `PT15M`, `PT2H`, `P1D`; must be empty for `CRON` |
| `timeZone` | IANA zone | optional (default `America/Toronto`) | a `CRON` is evaluated in it: 07:00 stays 07:00 local across DST |
| `parameters` | JSON object | optional | given to the job; checked by the job type |
| `isEnabled` | boolean | optional (default `true`) | |
| `startAt`, `endAt` | instant | optional | no run before `startAt` or after `endAt` |
| `misfirePolicy` | `FIRE_ONCE` \| `SKIP` | optional (default `FIRE_ONCE`) | a fire time found more than `misfireThresholdSeconds` late (server down): run once now, or skip it |
| `misfireThresholdSeconds` | int | optional (default 300) | 0 to 604800 |
| `timeoutSeconds` | int | optional (default: the job type's, else `scheduler.defaultTimeout`) | 1 to 604800; past it the run is interrupted, `TIMED_OUT` |
| `maxRetries`, `retryBackoffSeconds` | int | optional (0, 60) | 0 to 20; 1 to 86400. A failed run is retried after backoff × 2^n, capped at 1 hour |

Returned only (sending one gives `READ_ONLY`): `id`, `version`, `nextRunAt` (null: disabled, past `endAt`, or not computed yet), `lastRunAt`, `lastStatus` (a run status), `retryAttempt`, `runningOn` and `runningUntil` (the server instance running it, and its lease: it is running while `runningUntil` is ahead), `createdAt`, `createdBy`, `updatedAt`, `updatedBy`, and `_meta` as every record (§11).

On `PATCH`, a field left out keeps its value and `null` clears it. Switching a schedule from `CRON` to `INTERVAL` clears its `cronExpression` when you leave it out (and the reverse for `interval`); sending a value for the one the new type doesn't use is `NOT_ALLOWED`. Every problem comes back in one `422`, with codes such as `INVALID_CRON`, `INVALID_TIME_ZONE`, `NOT_ALLOWED`, `UNKNOWN_JOB`, `NOT_ALLOWED_FOR_JOB`, `ALREADY_EXISTS`, `OUT_OF_RANGE`, `READ_ONLY`. A `409 VERSION_CONFLICT` carries the schedule as it is now.

**Cron expressions**: five fields, `minute hour day-of-month month day-of-week`.

| Example | Means |
| --- | --- |
| `*/15 * * * *` | every 15 minutes |
| `0 7 * * *` | every day at 07:00 |
| `30 8 * * MON-FRI` | weekdays at 08:30 |
| `0 0 * * TUE` | every Tuesday at midnight |
| `0 9 * * MON#1` | the first Monday of the month at 09:00 |
| `0 17 * * 5L` | the last Friday of the month at 17:00 |
| `0 0 L * *` | the last day of the month |
| `0 6 1,15 * *` | the 1st and 15th at 06:00 |
| `@hourly`, `@daily`, `@weekly`, `@monthly`, `@yearly` | shortcuts |

Names (`JAN`, `MON`) are case-insensitive; `0` and `7` are both Sunday; `?` means "any day". When **both** day-of-month and day-of-week are restricted, a day matching **either** fires (`0 0 1 * MON` = the 1st and every Monday), as in standard cron. During DST changes, a time skipped by the spring-forward runs at 03:00, and a time that happens twice in the fall runs once. Use `GET .../preview` or `POST /scheduler/preview` to check an expression before relying on it.

```http
POST /scheduler/schedules
{
  "name": "Daily sales summary",
  "jobKey": "<a key from /scheduler/job-types>",
  "scheduleType": "CRON",
  "cronExpression": "0 7 * * MON-FRI",
  "timeZone": "America/Toronto",
  "maxRetries": 2
}
```

### Runs

A run is one execution: `trigger` is `SCHEDULE`, `RETRY` or `MANUAL`; `status` goes `QUEUED` (manual, waiting) → `RUNNING` → `SUCCEEDED`, `FAILED`, `TIMED_OUT` or `ABANDONED` (its server stopped). `SKIPPED` is a missed fire under `misfirePolicy: SKIP`, or a queued run whose schedule was deleted. A run still going is `QUEUED` or `RUNNING`; one that ended badly is `FAILED`, `TIMED_OUT` or `ABANDONED`. A run also carries `scheduleId`, `jobKey` (as it was), `requestedBy`, `parametersOverride`, `attempt`, `scheduledFor`, `startedAt`, `finishedAt`, `durationMs`, `instanceId`, `resultSummary` and `errorMessage`; `errorDetail` (the stack trace) only for holders of `scheduler.schedule.manage`. Filter them like any list: by `scheduleId`, `status`, `trigger`, dates.

**Run now** (`POST {path}/{id}/run-now`, the `runNow` action) queues a run that acts **as you**. In a company it gets your own permissions there, checked again when it starts, and `requestedBy` records you. It works on a disabled schedule too, to try a job before turning it on, and it does not change the regular schedule. One queued run per schedule at a time: a second request gets `409 RUN_ALREADY_QUEUED`. If the schedule is running at that moment, the queued run starts when that run ends. It answers with the schedule; follow the run in the schedule's runs (`QUERY /scheduler/runs` with `scheduleId`, newest first) or with `GET /scheduler/runs/{id}`.

**Jobs that ship with the server** (install-wide schedules, created on first start; change or delete them like any schedule):

| Job key | Default schedule | Does |
| --- | --- | --- |
| `scheduler.prune-runs` | `30 3 * * *` America/Toronto | deletes finished runs older than `scheduler.runRetention` (P90D); parameter `{"retention": "P30D"}` overrides it |
| `outbox.prune` | `45 3 * * *` America/Toronto | deletes delivered outbox messages older than `outbox.retention` (P7D) and dead ones older than `outbox.deadRetention` (P90D) |
| `audit.prune` | `0 4 * * *` America/Toronto | deletes audit entries older than `audit.retention` (P7Y, never less than P6Y); parameter `{"retention": "P10Y"}` overrides it |
| `users.purge-expired-sessions` | `15 * * * *` America/Toronto | deletes sessions that are logged out, expired or idle |

---

## 8. Document numbering

Numbers for issued documents, such as `INV-000042` or `CO-01203012346`. **Document types** are code: each module declares what it numbers and which values a caller passes in (`GET /numbering/document-types`). **Number series** are per company and say how the numbers look: a pattern, a mode, a start value. Each series keeps one **counter** per combination of parameter values, so every store and terminal counts on its own.

Declared document types: `gl.journal-entry` (`JE{SEQ:8}`), `masterdata.customer` (`CA{SEQ:6}`), `sales.invoice` (`INV-{SEQ:6}`) and `sales.credit-note` (`CN-{SEQ:6}`). A company gets each default series on its first use; any other `documentType` is `UNKNOWN_DOCUMENT_TYPE`.

| Method | Path | Body | Permission | Returns |
| --- | --- | --- | --- | --- |
| `GET` | `/numbering/document-types` | – | `.read` | `200 [documentType]` |
| `QUERY` | `/numbering/series` | a search (§6) | `.read` | `200 { "data": [series], "page": {...} }` |
| `GET` | `/numbering/series/new` | – | `.read` | `200` a new series' values |
| `POST` | `/numbering/series` | the series' fields | `.manage` | `201 series`, `Location` |
| `GET` | `/numbering/series/{id}` | – | `.read` | `200 series` |
| `PATCH` | `/numbering/series/{id}` | `version` + only the fields to change | `.manage` | `200 series` |
| `DELETE` | `/numbering/series/{id}?version=N` | – | `.manage` | `204` |
| `GET` | `/numbering/series/{id}/counters` | – | `.read` | `200 [counter]` |
| `POST` | `/numbering/series/{id}/counters/set-next` | `{ "params": {...}, "nextNumber": N }` | `.manage` | `200 series` |
| `GET` | `/numbering/series/{id}/history?limit=&offset=` | – | `.read` + `audit.history.read` | `200 { "data": [entry], "page": {...} }`, newest first (§5) |
| `QUERY` | `/numbering/counters` | a search (§6) | `.read` | `200 { "data": [counter], "page": {...} }` |

Permissions: `numbering.series.read` and `numbering.series.manage`, on **the request's company**. Another company's series is `404`. A series that has issued numbers (it has a counter: "used") is never deleted: set `isEnabled` to `false`. An unused one that isn't the default can be deleted (`DELETE ?version=` with the version you last read): `409 NUMBER_SERIES_IN_USE` once used, `409 NUMBER_SERIES_IS_DEFAULT` for the default (make another series the default first), `409 VERSION_CONFLICT`. A deleted series is gone from every route, and its code is free again for that document type.

**For the generic screens** (§11, docs/ARCHITECTURE.md §23): series are the resource `numberSeries` (`/numbering/series`) and their counters the read-only resource `numberSeriesCounter` (`/numbering/counters`), both in the menu group `system.numbering`: generic list, filters, record page and history. `documentType` is an `enum` whose `values` are the document types on this server, each with its name. The record page lists its counters (a layout collection whose `source` is `numberSeriesCounter` by `seriesId`). A series' `_meta.actions` offers **`setNext`** (a dialog with `nextNumber`) to holders of `.manage` when its document type has no parameters; a series whose type has parameters is moved with `set-next` and its `params`.

### Patterns

| Token | Means |
| --- | --- |
| `{SEQ:6}` | the counter, zero-padded to 6 digits (it grows past 6 instead of failing); exactly one per pattern |
| `{STORE_NO:3}` | a value the caller passes, left-padded with `0` to 3 characters; the width is required |
| anything else | literal text: printable ASCII, no spaces, no braces |

| Pattern | Values | Number |
| --- | --- | --- |
| `INV-{SEQ:6}` | | `INV-000042` |
| `CO-{STORE_NO:3}{TERMINAL_NO:2}{SEQ:6}` | store `12`, terminal `3`, counter 12346 | `CO-01203012346` |

Only the parameters the document type declares may appear. A pattern is at most 255 characters, and a number at most 50 at its padded widths. Parameter values are letters, digits and `-`, at most their width (longer is refused, never cut), and `12` and `012` are the same store.

### Series fields

| Field | Type | Create | Rules |
| --- | --- | --- | --- |
| `documentType` | string | required | a key from `GET /numbering/document-types`; cannot be changed afterwards |
| `code` | string | required | upper-case letters, digits, `-`, `_`, max 50; unique per document type in the company; cannot be changed (callers ask for a series by its code) |
| `description` | string | optional | max 255 |
| `pattern` | string | required | see above |
| `mode` | `GAPLESS` \| `GAPS_ALLOWED` | required | `GAPLESS`: a cancelled document gives its number back. `GAPS_ALLOWED`: it is lost, and nobody waits. Some types require `GAPLESS` (`gaplessRequired`) |
| `startValue` | int | optional (default 1) | the first number of every new counter; 1 to 999999999999999999 |
| `isDefault` | boolean | optional | the series used when a caller doesn't name one. On create, left out: `true` if the type has no default yet. Making a series the default takes the flag off the old one. It can't be set to `false`: make another series the default instead (`CANNOT_UNSET`) |
| `isEnabled` | boolean | optional (default `true`) | a disabled series gives no numbers (`409 NUMBER_SERIES_NOT_FOUND` to the caller) |

Returned only: `id`, `version`, `createdAt`, `createdBy` (the SYSTEM user for a built-in default, see below), `updatedAt`, `updatedBy`, `_refs`, and on `GET` and the writes `_meta` like every record (§11): `can.delete` is false once used or while the default, and `locked` is `["mode", "pattern", "startValue"]` once used.

- **A used series keeps its shape.** Once it has a counter, `pattern`, `mode` and `startValue` can't change (`409 NUMBER_SERIES_IN_USE`). To change the format, create a new series and make it the default.
- **Built-in default.** A company with no default series for a type gets the type's own default (e.g. `CO`) on the first number. It then shows up here created by the SYSTEM user. A disabled default is never replaced.
- Validation codes: `UNKNOWN_DOCUMENT_TYPE`, `INVALID_PATTERN` (the message says what and where), `GAPLESS_REQUIRED`, `ALREADY_EXISTS`, `INVALID_FORMAT`, `OUT_OF_RANGE`, `READ_ONLY`.

```http
POST /numbering/series
{
  "documentType": "<a key from /numbering/document-types>",
  "code": "WEB",
  "description": "Online orders",
  "pattern": "WEB-{SEQ:6}",
  "mode": "GAPS_ALLOWED"
}
```

### Counters

`GET .../counters` lists the series' counters: `scope` (`STORE_NO=012;TERMINAL_NO=03`, or `""` for a pattern without parameters), `params` (the same as values), `lastNumber`, `nextNumber` and `next` (that number as it will print).

**Continue an old system's numbering** with `set-next`. It creates the counter if needed:

```http
POST /numbering/series/{id}/counters/set-next
{ "params": { "STORE_NO": "12", "TERMINAL_NO": "3" }, "nextNumber": 5001 }
```

It answers with the series, as `GET` shows it. A counter only moves up (`409 COUNTER_CANNOT_DECREASE`): lowering it would issue numbers again. Sending the current next number changes nothing. If a gapless document is being saved on that counter at that moment, the request waits for it. Each move is in the series' history as `COUNTER_SET`.

`QUERY /numbering/counters` lists every counter of the company (`seriesId`, `scope`, `lastNumber`, `updatedAt`), read only.

## 9. General ledger

The books of the request's company: the **chart of accounts**, **fiscal years** with their periods, **dimensions**, **journal entries**, and two **reports**, the trial balance and the account ledger (docs/ARCHITECTURE.md §22).

**For the generic screens** (docs/ARCHITECTURE.md §23): on top of the routes below, `QUERY /gl/journal-entries`, `QUERY /gl/periods` and `QUERY /gl/fiscal-years` list them like any resource (§6: filters, `search`, `hasMore`, `_refs`); `GET /gl/fiscal-years/new` and `GET /gl/fiscal-years/{id}` are the generic form and record. Every answer that shows one journal entry or period (`GET`, posting, reversing, closing, reopening) carries `_refs` (the lines' accounts, the period) and `_meta`, whose `actions` say whether **Reverse**, **Close** or **Reopen** apply to it now. `/meta` describes those actions with their dialogs, the journal entry page (header and lines with debit / credit totals), and the two reports.

### Accounts

| Method | Path | Body | Permission | Returns |
| --- | --- | --- | --- | --- |
| `QUERY` | `/gl/accounts` | a search (§6) | `gl.account.read` | `200 { "data": [account], "page": {...} }` |
| `GET` | `/gl/accounts/{id}` | – | `gl.account.read` | `200 account` |
| `GET` | `/gl/accounts/{id}/history` | – | `gl.account.read` + `audit.history.read` | `200 { "data": [entry], "page": {...} }` (§5) |
| `POST` | `/gl/accounts` | the account's fields | `gl.account.manage` | `201 account`, `Location` |
| `PATCH` | `/gl/accounts/{id}` | `version` + only the fields to change | `gl.account.manage` | `200 account` |

| Field | Type | Create | Rules |
| --- | --- | --- | --- |
| `accountNo` | string | required | letters, digits, `.`, `-`, `_`, max 20; unique in the company, ignoring case. Sorted as text: use a fixed width (`1000`, `1010`) |
| `name` | string | required | max 100 |
| `description` | string | optional | max 255 |
| `accountType` | `ASSET` \| `LIABILITY` \| `EQUITY` \| `REVENUE` \| `EXPENSE` | required | debit-normal: `ASSET`, `EXPENSE` |
| `parentId` | id or `null` | optional | a **heading** account of the same company, for grouping. Not the account itself or one of its sub-accounts (`CYCLE`) |
| `isHeading` | boolean | optional (`false`) | a heading groups accounts and never takes postings. A heading with sub-accounts stays one (`HAS_CHILDREN`) |
| `manualPosting` | boolean | optional (`true`) | `false` for control accounts (receivables, payables, tax): only their module may post there, never a manual entry |
| `isEnabled` | boolean | optional (`true`) | accounts are never deleted: disable them |

Returned only: `id`, `companyId`, `version`, `createdAt`, `createdBy`, `updatedAt`, `updatedBy`, `deletedAt` (always `null`). Searches can use `parent.accountNo` (and other `parent.` fields) as well. Validation codes: `ALREADY_EXISTS`, `INVALID_FORMAT`, `INVALID_REFERENCE` (no such account in this company), `NOT_A_HEADING`, `CYCLE`, `HAS_CHILDREN`.

```http
POST /gl/accounts
{ "accountNo": "1000", "name": "Current assets", "accountType": "ASSET", "isHeading": true }

POST /gl/accounts
{ "accountNo": "1010", "name": "Bank", "accountType": "ASSET", "parentId": <the heading's id> }
```

### Fiscal years and periods

| Method | Path | Body | Permission | Returns |
| --- | --- | --- | --- | --- |
| `GET` | `/gl/fiscal-years` | – | `gl.period.read` | `200 [fiscalYear]`, oldest first, each with its `periods` |
| `POST` | `/gl/fiscal-years` | `{ "startDate": "2026-04-01" }` | `gl.period.manage` | `201 fiscalYear` |
| `GET` | `/gl/periods/{id}` | – | `gl.period.read` | `200 period` |
| `POST` | `/gl/periods/{id}/close` | – | `gl.period.manage` | `200 period` |
| `POST` | `/gl/periods/{id}/reopen` | – | `gl.period.reopen` | `200 period` |
| `GET` | `/gl/periods/{id}/history?limit=&offset=` | – | `gl.period.read` + `audit.history.read` | `200 { "data": [entry], "page": {...} }`: closes and reopens |

- A fiscal year is 12 monthly periods, created together, all `OPEN`. It starts on the 1st of a month (`NOT_FIRST_OF_MONTH`). The company's first year may start in any month; each later one must start the day after the previous one ends (`NOT_CONTIGUOUS`). So the first year sets the company's year-end.
- Names: a year starting in January is `2026`, otherwise `2026-2027`. A period is named by its month (`2026-04`).
- Entries (once posting exists) must be dated in an `OPEN` period. Closing a period stops all posting into it. Reopening is a separate permission, so the person who closes the books isn't necessarily allowed to reopen them. Closing a closed period, or reopening an open one, is `409 PERIOD_ALREADY_CLOSED` / `PERIOD_ALREADY_OPEN`.
- Another company's periods are `404`.

### Dimensions

Extra tags on journal lines beyond the account, defined by each company: `STORE`, `PROJECT`, `DEPARTMENT`... and their values (`STORE` = `012` "Downtown"). Journal entries will carry them; reports by account ignore them.

| Method | Path | Body | Permission | Returns |
| --- | --- | --- | --- | --- |
| `QUERY` / `GET` / `GET .../history` | `/gl/dimensions`, `/gl/dimension-values` | a search (§6) | `gl.dimension.read` | as for products (§5) |
| `POST` | `/gl/dimensions` | `{ "code": "STORE", "name": "Stores" }` | `gl.dimension.create` | `201 dimension` |
| `POST` | `/gl/dimension-values` | `{ "dimensionId": 3, "code": "012", "name": "Downtown" }` | `gl.dimension.create` | `201 value` |
| `PATCH` | `/gl/dimensions/{id}`, `/gl/dimension-values/{id}` | `version` + `name` and/or `isEnabled` | `gl.dimension.update` | `200` |
| `GET` | `/gl/accounts/{id}/dimension-rules` | – | `gl.account.read` | `200 [ { "dimensionCode", "rule" } ]` |
| `PUT` | `/gl/accounts/{id}/dimension-rules` | `{ "version": N, "rules": { "PROJECT": "REQUIRED", "STORE": "NOT_ALLOWED" } }` | `gl.account.manage` | `200` the rules |

- **Codes are fixed once created** (a `PATCH` of `code` is refused). Dimension codes: upper case, digits, `_`, max 20, unique in the company. Value codes: letters, digits, `.`, `-`, `_`, max 50, unique **within their dimension**: a duplicate is `409 DUPLICATE_VALUE`. Codes match ignoring case.
- Nothing is deleted: disable a dimension or a value (`isEnabled: false`) and it takes no new postings.
- Values can be searched by their dimension: `{"where": {"field": "dimension.code", "op": "equals", "value": "STORE"}}`.
- **Account rules** say which dimensions an account's lines must carry (`REQUIRED`) or may not carry (`NOT_ALLOWED`); any other dimension is optional. `PUT` replaces all of them (`{}` removes them all). Rules are part of the account: send the **account's** `version`, which goes up by one, and the change shows in the account's history as `dimensionRules`. Codes: `UNKNOWN_DIMENSION`, `INVALID_VALUE`.

### Journal entries

| Method | Path | Body | Permission | Returns |
| --- | --- | --- | --- | --- |
| `POST` | `/gl/journal-entries` | the entry (below); optional `Idempotency-Key` header | `gl.journal.post` | `201 entry`, `Location` |
| `GET` | `/gl/journal-entries?from=&to=&sourceType=&limit=&offset=` | – | `gl.journal.read` | `200 { "data": [entry without lines], "page": {...} }`, newest posting date first |
| `GET` | `/gl/journal-entries/{id}` | – | `gl.journal.read` | `200 entry` with its lines |
| `POST` | `/gl/journal-entries/{id}/reverse` | `{ "postingDate": "2026-02-01", "description": "optional" }` | `gl.journal.reverse` | `201 entry` (the reversal), `Location` |
| `GET` | `/gl/journal-entries/{id}/history?limit=&offset=` | – | `gl.journal.read` + `audit.history.read` | `200 { "data": [entry], "page": {...} }`: `POSTED`, `REVERSED` |

```http
POST /gl/journal-entries
Idempotency-Key: 2f1c6a52-6d0e-4b8e-9a3c-0c5f0b7f4a11
{
  "postingDate": "2026-01-15",
  "description": "Office supplies",
  "lines": [
    { "accountNo": "5000", "debit": "123.45", "description": "Paper", "dimensions": { "PROJECT": "P1" } },
    { "accountNo": "1010", "credit": "123.45" }
  ]
}
```

- **Lines:** at least two, at most 1,000. Each has an `accountNo` and exactly one of `debit` / `credit` above zero, as a string (`"123.45"`) or a number, rounded to the company's currency (2 decimals in CAD). Debits must equal credits (`UNBALANCED`). `description` and `dimensions` (`{dimension code: value code}`) are optional.
- **Accounts:** of this company, enabled, not a heading (`UNKNOWN_ACCOUNT`, `ACCOUNT_DISABLED`, `HEADING_ACCOUNT`). Control accounts (`manualPosting: false`) take no manual entries (`CONTROL_ACCOUNT`). Each account's dimension rules apply (`DIMENSION_REQUIRED`, `DIMENSION_NOT_ALLOWED`).
- **Period:** the posting date must fall in an `OPEN` period: `409 PERIOD_NOT_FOUND` (no fiscal year covers it) or `PERIOD_CLOSED`.
- **Numbers** are `JE00000001`, `JE00000002`... per company, with no gaps: a refused entry takes no number. The format can be changed with a number series for `gl.journal-entry` (§8).
- **Posted entries never change.** To correct one, reverse it: the reversal has the same lines with debit and credit swapped, on a date in an open period (the original may be in a closed one), and both entries point at each other (`reversalOfId`, `reversedById`). An entry is reversed once (`ALREADY_REVERSED`); a reversal can't be reversed (`CANNOT_REVERSE_A_REVERSAL`): post a new entry instead.
- **The entry returned:** `id`, `entryNo`, `postingDate`, `periodId`, `description`, `sourceType` (`MANUAL`, or e.g. `sales.invoice` for entries other modules post), `sourceId`, `sourceNo`, `reversalOfId`, `reversedById`, `currency`, `total`, `postedAt`, `postedBy`, and `lines`: `lineNo`, `accountId`, `accountNo`, `accountName`, `debit`, `credit` (one is `"0.00"`), `description`, `dimensions`.

**Idempotency-Key** (optional, recommended for any client that retries): send a new unique value, such as a UUID, with each new entry. If the response is lost and you send the same request again with the same key, the entry is not posted twice: you get the first one back, with the header `Idempotent-Replayed: true`. The same key with a different body is `409 IDEMPOTENCY_KEY_REUSED`; the order of an object's keys, spacing, and how a number is written (`1.5` or `1.50`) don't make a body different, but array order and string values do (`"10.5"` is not `"10.50"`). A request that was refused (422, 409) keeps nothing, so you can fix it and resend with the same key. Keys are remembered for 7 days, per user.

### Reports

| Method | Path | Permission | Returns |
| --- | --- | --- | --- |
| `GET` | `/gl/reports/trial-balance?from=&to=[&dimension=&value=][&includeZero=true]` | `gl.report.read` | `200` the trial balance |
| `GET` | `/gl/reports/account-ledger?accountNo=&from=&to=[&dimension=&value=]` | `gl.report.read` | `200` the account's lines |
| `GET` | `{either path}/export?format=csv\|xlsx\|pdf&<the same parameters>` | `gl.report.read` | `200` the report as a file |

**Export** (every report, `/meta` lists the formats in its `export`): the same parameters as the report, plus `format`. The answer is the file, named like `Balance de vérification 2026-12-03.xlsx` (`Content-Disposition`, as for lists, §6). A bad parameter is refused as the report refuses it (`400 INVALID_PARAMETER`, `422 REQUIRED`...); `format` missing or unknown is `422 INVALID_VALUE` on `format`.
- `xlsx`: the report's title, the parameters given, the currency and the figures (an account's opening and closing) above the table; rows indented by their level, headings in bold, then the totals row; amounts are numbers at the currency's decimals.
- `csv`: the table only (header, rows, then a `Total` row), as for lists: comma, UTF-8 with a BOM, numbers with a dot. The figures aren't in it; take the xlsx for them.
- `pdf`: the page to print or send, in your language: the company's name, the title, the parameters, the currency and the figures (with their currency sign), then the table (amounts without the sign; levels indented, headings in bold, the totals last); every page has the title at the top and "printed at ... by ..." and "Page X de Y" at the bottom. Letter, landscape when the columns need it. At most 5,000 rows (`422 TOO_MANY_ROWS` on `format`: take the xlsx). `503 PDF_UNAVAILABLE` when the PDF service is down: retry later, the other formats still work.

- **`from` and `to` are required** (`to` on or after `from`). Both reports can be limited to one dimension value: `dimension=STORE&value=012` (both, or neither).
- **Amounts are signed, debit-positive:** a debit balance is positive, a credit balance negative (sales show as `-1050.00`). `closing = opening + debits - credits`.
- **Opening** is everything before `from`, for every account. There is no year-end close yet, so revenue and expense openings include earlier years.
- **Trial balance:** `rows` follow the chart (account-number order, each heading before its accounts, `level` = depth), each with `amounts {opening, debits, credits, closing}`. A heading shows the sum of what's under it. Accounts with nothing to show are left out unless `includeZero=true`. `totals` adds up the posting accounts: when the books balance, opening and closing are `0.00` and debits equal credits.
- **Drill-downs** (`/meta`, links): a trial balance row and each of its amounts open the account's ledger for the same dates and dimension filter (not on a heading); a ledger line opens its journal entry, its `sourceNo` the document that posted it.
- **Account ledger:** one posting account's `opening`, `debits`, `credits`, `closing`, and its `lines` in date order: `entryId`, `entryNo`, `lineNo`, `postingDate`, `description` (the line's, else the entry's), `sourceType`, `sourceId`, `sourceNo`, `debit`, `credit`, the running `balance`, `dimensions`. At most 5,000 lines (`TOO_MANY_LINES`: narrow the dates). Codes: `UNKNOWN_ACCOUNT`, `HEADING_ACCOUNT`.
- Other codes: `REQUIRED`, `BEFORE_FROM`, `UNKNOWN_VALUE` (no such dimension value); a date that doesn't parse is `400 INVALID_PARAMETER`.

## 10. Company: settings and exchange rates

Both on the entity routes of §5 (`QUERY`, `GET`, `/new`, `/history`, `PATCH`; `POST` and `DELETE` for rates).

### The company's settings

| Method | Path | Permission |
| --- | --- | --- |
| `QUERY` | `/company/companies` | `company.settings.read` |
| `GET` | `/company/companies/{id}` | `company.settings.read` |
| `PATCH` | `/company/companies/{id}` | `company.settings.update` |
| `GET` | `/company/companies/{id}/logo` | `company.settings.read` |
| `PUT` | `/company/companies/{id}/logo` | `company.settings.update` |
| `DELETE` | `/company/companies/{id}/logo` | `company.settings.update` |

You only ever see the company of the request (`X-Company-Id`, else your default): `QUERY` returns that one row, another company's id is `404`. Use the `companyId` from `GET /auth/me`.

Fields: `code`, `description`, `baseCurrencyCode` (ISO 4217, e.g. `CAD`), `defaultLanguage` (`fr` or `en`), `timeZone` (an IANA region, `America/Toronto` by default: the company's day for new documents, and the zone moments are shown in for users without their own; else `422 UNKNOWN_TIME_ZONE`), `isEnabled`, plus `id`, `version`, `createdAt`, `createdBy`, `updatedAt`, `updatedBy`. `code`, `baseCurrencyCode` and `isEnabled` are `READ_ONLY` (they are set when the company is made). A new `defaultLanguage` applies from the next request, for users who haven't chosen their own.

**Print settings** (what PDFs say about the company), all optional and changed like `description`: `legalName` (printed name; else the description, else the code), `phone`, `email`, the address (`addressLine1`, `addressLine2`, `city`, `provinceCode`, `postalCode`, `countryCode`, default `CA`; a Canadian address is checked as a customer's: `UNKNOWN_PROVINCE`, postal code `A1A 1A1`), `gstNumber` (`123456789 RT0001`, the space optional) and `qstNumber` (`1234567890 TQ0001`), else `INVALID_FORMAT`. `/meta` lays them out in the `print` and `address` sections.

**Logo**, printed at the top of every PDF: `PUT .../logo` with the image as the body (not JSON) and its `Content-Type`, `image/png` or `image/jpeg`; it replaces the one there was. At most 500 KB and 4,000 pixels a side. Answers `{ "contentType": "image/png", "width": 240, "height": 80, "bytes": 5321 }`. Refused (422 on `logo`): `REQUIRED` (empty body), `IMAGE_TOO_LARGE` (`params.max`, in KB), `UNSUPPORTED_IMAGE` (not a PNG or JPEG, or not the type it says), `INVALID_IMAGE` (doesn't decode, or too many pixels). `GET .../logo` answers the image with its own `Content-Type`, `DELETE` answers `204`; both are `404 LOGO_NOT_FOUND` without one. A change shows in the company's history as `logo`: `image/png 240 x 80`. `/meta` gives the company a custom `logo` tab (texts `upload`, `remove`, `hint`, `none`) for the client to build.

```http
PATCH /company/companies/1
{ "version": 0, "description": "Les Constructions Sapete", "defaultLanguage": "fr" }
```

### Exchange rates

| Method | Path | Permission |
| --- | --- | --- |
| `QUERY` | `/company/exchange-rates` | `company.exchangeRate.read` |
| `GET` | `/company/exchange-rates/{id}` | `company.exchangeRate.read` |
| `POST` | `/company/exchange-rates` | `company.exchangeRate.create` |
| `PATCH` | `/company/exchange-rates/{id}` | `company.exchangeRate.update` |
| `DELETE` | `/company/exchange-rates/{id}?version=N` | `company.exchangeRate.delete` |

A rate is what **one unit of the currency is worth in the company's base currency**, from `startingDate` until the next rate of that currency starts. Each company keeps its own.

| Field | Type | Create | Rules |
| --- | --- | --- | --- |
| `currencyId` | integer | required | a currency (§5); can't change once created; not the base currency (`BASE_CURRENCY`: its rate is always 1) |
| `startingDate` | date | required | one rate per currency and date (`RATE_EXISTS`) |
| `rate` | decimal | required | above zero (`TOO_SMALL`), at most 10 decimals (`TOO_MANY_DECIMALS`) |

```http
POST /company/exchange-rates
{ "currencyId": 2, "startingDate": "2026-11-27", "rate": "1.3650" }
```

Means 1 USD = 1.3650 CAD from 2026-11-27. To find the rate of a date, take the latest `startingDate` on or before it: `QUERY` with `currency.code` equals `USD`, `startingDate` `lessThanOrEquals` the date, sorted by `startingDate` `desc`, `limit` 1. A deleted rate can be entered again on the same date.

## 11. UI metadata (`GET /meta`)

What the caller may see and do in the request's company, for building menus, lists and forms (docs/ARCHITECTURE.md §23). Any signed-in user may call it.

```
GET /meta
Authorization: Bearer <token>
X-Company-Id: 2            (multi-company users)
If-None-Match: "<etag>"    (optional: 304 when nothing changed)
```

```json
{
  "apiVersion": 1,
  "language": "fr",
  "menu": [{ "module": "masterdata.items", "label": "Articles", "resources": ["product", "productCategory"],
             "reports": [], "screens": [] }],
  "resources": [{
    "key": "product", "label": "Produits", "labelOne": "Produit", "module": "masterdata.items", "path": "/masterdata/products",
    "can": { "read": true, "create": true, "update": true, "delete": true, "history": false },
    "idField": "id", "versionField": "version",
    "title": "productNo", "subtitle": "name",
    "listColumns": ["productNo", "name", "productCategoryId", "unitAmount", "isEnabled"],
    "defaultSort": [{ "field": "productNo", "dir": "asc" }],
    "fields": [
      { "name": "productNo", "label": "No de produit", "type": "string", "required": true, "unique": true, "maxLength": 50,
        "filterable": true, "sortable": true, "operators": ["equals", "notEquals", "in", "isNull", "contains", "startsWith", "like"],
        "writable": { "create": true, "update": true } },
      { "name": "productCategoryId", "type": "reference", "ref": "productCategory", "required": true, "unique": false,
        "filterable": true, "sortable": false, "operators": ["equals", "..."], "writable": { "create": true, "update": true } },
      { "name": "unitAmount", "type": "decimal", "required": true, "unique": false, "min": "0", "scale": 4,
        "format": "money", "currencyField": "currencyId", "filterable": true, "sortable": true, "operators": ["..."],
        "writable": { "create": true, "update": true } }
    ]
  }]
}
```

- **Labels** are in your language (see §2, "Language"): `language` at the top, `label` on each menu group, resource (`labelOne`: singular), field and enum value (`values: [{ "value": "ASSET", "label": "Actif" }]`). Each language has its own `ETag`.
- **Only what you can read:** a resource without its read permission is absent (and so is its menu entry), and so is a field with a read permission you lack.
- **`key`** is the entity's name, the same one audit histories use. Resources are listed in the order the modules register them.
- **`can`**: the actions you hold the permission for. `history` needs `audit.history.read`. A hand-written write counts when it accepts the generic body on the same path (accounts: `gl.account.manage`).
- **`writable`**: whether a form may send the field when creating / updating: you can do the action, the field isn't server-managed (`id`, `version`, `createdAt`...) or immutable (on update), and you hold its write permission, if it has one. The server checks again on every write.
- **`type`**: `string`, `integer`, `decimal`, `boolean`, `date`, `timestamp`, `enum` (with `values`), `json` (a JSON object, edited as such: a schedule's `parameters`; filterable with `isNull` only, never sorted), or `reference` (with `ref`, the target resource's `key`) for a foreign key whose target you can read. A foreign key to something you can't read is a plain `integer`. Some enums list what this server declares (a number series' `documentType`, a schedule's `jobKey`): a row may still hold a value that is no longer listed; show it as it is.
- **`lookup`** (on some string fields, and collection columns): `{ "resource", "field", "where": [{ "field", "value" }] }`: the value names a record of `resource` by its `field`, so offer a picker of those records (narrowed to the ones whose `where` fields equal those values) that fills the field, as for report and action parameters. The value stays a plain string, checked by the server on save. Sent only when you can read that resource and field; otherwise it is a text box. First use: the sales invoice's reason codes (§13e).
- **`visibleWhen`** (on some fields): `{ "field", "values" }`: show the field, and send it, only while that other field of the record (an `enum`) holds one of `values`, as a schedule's `cronExpression` for `scheduleType` `CRON`. Hidden, it keeps no value of its own: the server's rules decide what a hidden field may hold (a schedule clears the expression its type doesn't use).
- **`searchable`**: `QUERY`'s `"search"` works for this resource (§6).
- **`layout`**: how one record is laid out. `sections` (header fields by name, on `columns` columns), `collections` (tables of child rows: `columns` described like fields, `footerSums`, `editable`; `source: {resource, field}` says where the rows are: `QUERY` that resource where `field` equals the record's id), `summary` (read-only totals), `tabs` (`[{ name, label, custom, texts }]`: `history` is built in; a `custom` tab is one the client builds itself, with the words it shows in `texts`, such as a role's `permissions` tab: `{ "permission": "Permission", "description": "Description" }`). `derived: true` when the resource declares none (its own fields, then created / updated, then one table per child resource). Each section also has `promoted` and `additional`, subsets of its `fields` by importance (NAV's): show `promoted` ones in the section's header while it is collapsed, hide `additional` ones behind "Show more"; the others are standard. Both are `[]` when nothing is marked. `factboxes`: panels beside the record, those you may open: `{name, label, link}` and, for a list, `columns` and `limit`. A report link: fill its values from the open record, `GET` the report and show its figures (a figures-only report: no rows). A list link: `QUERY` the list with its `where` (values filled in), `page.limit` = `limit`, and show those columns; "See all" opens the list with the same filter. Refresh them when the record opens or is saved. Today: on a customer, "Ventes" (their statistics) and "Dernières factures"; on a sales invoice, its customer's statistics.
- **`reports`** (top level, and per menu group): the reports you may run, for one generic report page: `params` (the form, described like fields), `figures` (values of the whole answer, shown above the rows: an account's opening and closing), `rows` (where the rows are in the answer), `columns` (`path` into a row such as `amounts.closing`, `label`, `type`, `format`, `total`: the path of its total in `totals`), `level` (a row's indentation, e.g. the chart's depth), `emphasis` (a row field marking rows to show in bold: headings). A string parameter that names a record may have `lookup: {resource, field, where}`: offer a picker of that resource (`QUERY`) and put the chosen row's `field` in the parameter (the account ledger's `accountNo`, the dimension `code`, the value `code`). `where` narrows the picker: each `{field, value}` is an `equals` filter, each `{field, param}` an `equals` on another parameter's current value (dimension values: `dimension.code` = the `dimension` parameter), left out while that parameter is empty. Without `lookup` (the caller can't read the resource), a text box. Money columns and figures may have `currencyField`: unlike a field's, it is a path **from the answer's root** to an ISO currency **code** (`"currency": "CAD"` in both GL reports), the same for every row; without it, the company's currency. Run it with `GET {path}?param=value...`. `drillDown` on the report (a row opened: double-click, Enter), on each column (that cell clicked) and on each figure is a **link** (below) or `null`. `hidden: true`: not in the menu, opened from a record (a FactBox's). A figures-only report has `rows: null`, no `columns` and `export: []`.
- **`actions`**: what the resource does besides create / update / delete, among those you hold the permission for: `name`, `label`, `scope` (`record`: on one record, see its `_meta.actions`; `resource`: on the list), `method`, `path` (`{id}` to fill in), `confirm` (ask first), `params` (described like fields: the action's dialog; `secret: true` on a value to mask and never keep, such as a password), `bulk` (null, or `{path, max, confirm}` when a record action also runs on selected rows: see below).
- **`fields[].drillDown`** (only when there is one): where the field's value leads, a **link**. Today: a journal entry's `sourceNo` opens the document that posted it. A `reference` field needs none: open its record as always.
- **`navigate`**: a document's Navigate (NAV's): `[{label, link}]`, one line per kind of entry its record may have posted, among those you can read. Today: a sales invoice's journal entries, its posting and any reversal of it. Run each link with the open record as the row; a draft simply finds nothing.

**Links** (`drillDown`, `navigate`). The target is one of:

| Link | Open |
| --- | --- |
| `{"report": "glAccountLedger", "params": {"accountNo": {"row": "accountNo"}, "from": {"param": "from"}}}` | that report with those parameters (the others empty), and run it once its required ones are set |
| `{"record": "glJournalEntry", "id": {"row": "entryId"}}` | that record |
| `{"record": {"by": {"row": "sourceType"}, "resources": {"sales.invoice": "salesInvoice"}}, "id": {"row": "sourceId"}}` | the record of the resource named for the row's `sourceType`; a type not in `resources` (or `MANUAL`) leads nowhere |
| `{"list": "glJournalEntry", "where": {"and": [{"field": "sourceId", "op": "equals", "value": {"row": "id"}}]}}` | that list, `QUERY`ed with this `where` |

Each value is `{"row": path}` (a field of the clicked row, record or report row; `amounts.closing` style paths), `{"param": name}` (the report's current parameter) or `{"value": x}` (a constant, a list for `in`). Fill them in, then open the target. `"unless": "isHeading"` turns the link off on a row where that boolean is true (trial balance headings). A link to something you can't read isn't sent at all.

**Actions on selected rows.** `POST {bulk.path}` (e.g. `/sales/invoices/post/bulk`) with `{"ids": [12, 13], "params": {...}}` (`params`: the single action's body, optional). Ask `bulk.confirm` first, `{count}` filled with the number of rows. The whole request is refused before anything runs on a bad body (`400 INVALID_BODY`), a missing permission (`403`), `ids` empty or not positive integers (`422`), or more than `bulk.max` ids (`422 TOO_MANY_IDS`). Otherwise each id runs on its own, in the order sent (repeats dropped), and the answer is always `200`:

```json
{ "results": [ { "id": 12, "ok": true },
               { "id": 13, "ok": false, "error": { "status": 409, "code": "ALREADY_POSTED", "detail": "..." } } ],
  "summary": { "ok": 1, "failed": 1 } }
```

`error` is what the single call would have answered for that id (translated, with `errors` on a 422). One refusal doesn't undo the others: show the failures with their message and reload the list.
- **`screens`** (top level, and per menu group): screens the client builds itself, for what is neither a resource nor a report, among those you may see. Each has `key`, `label`, `module`, `path` (where its routes start), `can` (what you may do there, such as `manage`), `texts` (every word it shows, by name) and `values` (labelled value lists). A screen's permission may be one of several: you see it if you hold any. **`fields`**: the screen's records by group (`{"schedule": [field...], "run": [...]}`), each field shaped like a resource's (§11): `name`, `label`, `type`, `values` (labelled), `required`, `maxLength` / `min` / `max` when set, `writable {create, update}` (for you: the screen gives each group to some of its capabilities), plus `multiple: true` (a list of such values), `lookup` (a picker, as for report parameters) and `visibleWhen: {field, values}` (shown and sent only while that field of the group has one of those values; `required` applies while shown). Types are those of resources, plus `json` (an object edited as such) and `map` (an object whose values are among `values`). Rows the screen's routes answer with carry `_meta` like records: `can` (what you may do with that row) and `locked` (fields fixed in its state). Today there is one: `member`, the company's members (§12). (The scheduler's `schedule` screen was replaced by resources on 2026-12-08, §7.)

  ```json
  { "key": "member", "label": "Accès à l'entreprise", "module": "users", "path": "/access/members",
    "can": { "manage": true },
    "texts": { "userNo": "No d'utilisateur", "roles": "Rôles", "overrides": "Exceptions", "...": "..." },
    "values": { "effect": [{ "value": "GRANT", "label": "Accordée" }, { "value": "DENY", "label": "Refusée" }] } }
  ```
- **Display hints:** `title` / `subtitle` name a row (pickers, modal titles); `listColumns` are the columns to show first; `defaultSort` is the first order (send it as the `QUERY` `sort`). Where a record opens is the client's choice (there is no `presentation` since 2026-12-03). Decimals have a `scale` (decimals to show and accept: sending more is `422 TOO_MANY_DECIMALS` when the server declares it); `format` is `money` (in the currency `currencyField` names, else the company's currency), `percent` (5.25 means 5.25 %) or `multiline` (a text area). `currencyField` is a path: `currencyId` on the row itself, or `order.currencyId` for a document's lines, which are in their header's currency. A money field with `"rounded": true` is a real amount (a total, a limit) and accepts at most its currency's decimals (2 for CAD, 0 for JPY). More is `422 TOO_MANY_DECIMALS` with `params: {"scale": 0, "currency": "JPY"}`, also when only the currency changes. A document's `/calculate` reports it in `errors`, for lines you didn't resend as well. Amounts without it (unit prices) follow `scale` only. `quickEntry`, only when declared: `false` means Enter should skip the field (a credit note's credited invoice, an address's second line; Tab still reaches it), `true` makes a multi-line text an Enter stop. Header fields and line columns alike.
- `maxLength`, `min`, `max` appear only when the field has them (decimals as strings, like every amount). `operators` (for `QUERY` filters, §6) appear only on filterable fields.
- **`ETag`**: send it back in `If-None-Match` and the answer is `304` with no body until your permissions, the company or the server's resources change.

---

## 11b. Role Center (`GET /home`)

The caller's home page: cues, each a filtered list and how many rows it holds right now. Not cached (unlike `/meta`): fetch it when the home page opens or refreshes.

```json
{ "today": "2026-12-05",
  "groups": [ { "module": "sales", "label": "Ventes", "cues": [
    { "key": "salesDraftInvoices", "label": "Factures brouillons", "count": 2, "more": false,
      "link": { "list": "salesInvoice", "where": { "and": [
        { "field": "kind", "op": "equals", "value": { "value": "INVOICE" } },
        { "field": "status", "op": "equals", "value": { "value": "DRAFT" } } ] } } } ] } ] }
```

- Only cues whose list you can read are listed, grouped by module in the menu's order. Today: sales (draft invoices, draft credit notes, invoices posted this month) and GL (entries this month, open periods).
- `link` is a list link (as in `/meta`) with every value already filled in: "this month" is `invoiceDate >= 2026-12-01`, from the company's today. Opening it shows exactly the rows counted.
- `more: true`: at least `count` (10,000) rows. `count: null`: that cue couldn't be counted (logged on the server); show it without a number.
- `key` is stable: keep a user's hidden or reordered cues in their preferences.
- **KPIs**: each group also has `kpis: [{key, label, value, type, format, currency, link}]`, a report's figure computed for you (today: sales, "Ventes du mois", net sales this month in the base currency). Show `value` with `format` (`money` in `currency`); `link` opens the report with the same parameters, filled in. `value: null`: it couldn't be computed.

## 12. Users, roles and access

Who may do what, through the API (docs/ARCHITECTURE.md §16.15). Three things, under `/access`:

- **User accounts**: install-wide, one per person (login name `userNo`, name, password).
- **Roles**: each company's own named sets of permissions (`ACCOUNTANT`, `CLERK`). Companies set up alike use the same codes, but a change to company 2's `ACCOUNTANT` stays in company 2.
- **Members**: per company. A user may work in a company once they are a member of it; their roles (that company's) and per-user overrides (`GRANT` / `DENY` one permission) apply in that company only.

The role and member routes always act on **the request's company** (`X-Company-Id`, else your default). Two actions on a user reach several companies at once (below, "Across companies").

A new person needs all three steps before they can log in: create the account, set its password, give it access to a company.

```http
POST /access/users                     { "userNo": "MARIE", "name": "Marie Tremblay" }          -> 201 { "id": 7, ... }
POST /access/users/7/password          { "password": "at least 8 characters" }                  -> 204
PUT  /access/members/7                 { "roles": ["ACCOUNTANT"] }                               -> 200 member
```

| Method | Path | Body | Permission | Returns |
| --- | --- | --- | --- | --- |
| `GET` | `/access/permissions` | – | `users.role.read` or `users.access.read` | `200 { "data": [{ name, description, declared, group, field, fields }] }`, every permission the code declares |
| `QUERY` | `/access/users` | search (§6) | `users.user.read` | `200` page |
| `GET` | `/access/users/{id}` | – | `users.user.read` | `200 user` |
| `GET` | `/access/users/{id}/history` | – | `users.user.read` + `audit.history.read` | account changes (§5) |
| `POST` | `/access/users` | `userNo`, `name`, `isEnabled`? | `users.user.manage` | `201 user`, `Location` |
| `PATCH` | `/access/users/{id}` | `version` + `name`? `isEnabled`? | `users.user.manage` | `200 user` |
| `POST` | `/access/users/{id}/password` | `{ "password": "..." }` | `users.user.manage` | `204` |
| `POST` | `/access/users/{id}/assign-role` | `{ "role": "ACCOUNTANT", "companies": [2, 3] }` | `users.access.manage` in each company | `200 { "data": [member] }` |
| `POST` | `/access/users/{id}/copy-access` | `{ "from": 2, "to": [3, 4] }` | `users.access.read` in `from`, `users.access.manage` in each of `to` | `200 { "data": [member] }` |
| `QUERY` | `/access/roles` | search (§6) | `users.role.read` | `200` page |
| `GET` | `/access/roles/{id}` | – | `users.role.read` | `200 role` |
| `GET` | `/access/roles/{id}/history` | – | `users.role.read` + `audit.history.read` | role changes, permissions included |
| `GET` | `/access/roles/{id}/permissions` | – | `users.role.read` | `200 { roleId, code, version, allPermissions, permissions: [{ name, description, declared }] }` |
| `POST` | `/access/roles` | `code`, `name`, `description`?, `allPermissions`?, `isEnabled`?, `permissions`? | `users.role.manage` | `201 role`, `Location` |
| `PATCH` | `/access/roles/{id}` | `version` + any of the above but `code` | `users.role.manage` | `200 role` |
| `GET` | `/access/members` | – | `users.access.read` | `200 { "data": [member] }`, by user number |
| `GET` | `/access/members/{userId}` | – | `users.access.read` | `200 member` |
| `PUT` | `/access/members/{userId}` | `isEnabled`?, `roles`?, `overrides`? | `users.access.manage` | `200 member` |

Users and roles are never deleted: set `isEnabled` to `false`. A disabled user can't log in and their sessions end at once; a disabled role gives nothing to anyone.

**Fields**

| Resource | Field | Rules |
| --- | --- | --- |
| user | `userNo` | required; letters, digits, `.`, `_`, `-`, `@`, starting with a letter or digit, max 50; unique without regard to case; cannot be changed; `SYSTEM` is reserved |
| user | `name` | required, max 255 |
| role | `code` | required; upper-case letters, digits, `_`, starting with a letter, max 50; unique in the company; cannot be changed |
| role | `name` / `description` | required, max 255 / optional, max 255 |
| role | `allPermissions` | every permission, including ones added by future releases |
| role | `permissions` | a list of names from `/access/permissions`; replaces the role's list (left out: unchanged). Changing it moves `version` too |

A password is 8 to 256 characters. Setting it ends the user's sessions. The `SYSTEM` user (the server's own) can't be changed or given access.

**A member**

```json
{
  "companyId": 2, "userId": 7, "userNo": "MARIE", "name": "Marie Tremblay",
  "userEnabled": true,
  "isEnabled": true,
  "roles": [{ "id": 3, "code": "ACCOUNTANT", "name": "Accountant", "isEnabled": true }],
  "overrides": { "gl.period.reopen": "DENY" },
  "permissions": ["gl.account.read", "gl.journal.post", "gl.journal.read"]
}
```

In `/meta`, the `member` screen describes these fields (`fields.member`): `isEnabled`, `roles` (`multiple`, a `lookup` on `role.code`) and `overrides` (`map` of `GRANT` / `DENY`, keyed by the permissions of `GET /access/permissions`) are writable with `manage`; `userNo`, `name`, `userEnabled` and `permissions` are shown only.

**The permission catalogue.** Each permission has a `group`, the resource it belongs to (`masterdata.product` for `masterdata.product.read` and for `masterdata.product.field.cost.read`): list a resource's permissions together. `field` is `true` for a field permission, which hides fields rather than allowing an action; its `fields` lists what it hides, as `entity.field` (`["product.unitCost", "priceChangeLine.unitCost", "priceChangeLine.marginPercent", "inventoryJournalLine.unitCost"]` for the cost); `[]` for the others. A role's `GET /access/roles/{id}/permissions` items have the same shape. A field you may not read is left out of every answer and is `UNKNOWN_FIELD` in filters, sorts and bodies; its changes show as `{"masked": true}` in histories, document lines included.

`permissions` is what the roles and overrides give in this company now (empty while the user or the membership is disabled). In `PUT`, each part you send **replaces** what is stored, and the parts you leave out stay as they are: `{"roles": []}` removes every role, `{"overrides": {}}` removes every override, `{"isEnabled": false}` takes the company away without forgetting the roles. A user who isn't a member yet becomes one (enabled unless you send `isEnabled: false`), and a company they gain becomes their default if they had none.

**The rules every change obeys.** Each is checked inside the change's transaction, and a refused change writes nothing:

| Rule | Refused with |
| --- | --- |
| You can only give permissions you hold yourself in the request's company: a role you assign, a `GRANT`, a `DENY` you take away, a permission you add to a role. Only someone holding every permission can create or give an `allPermissions` role. No change may give *you* a permission you don't hold, in any company. | `403 CANNOT_GRANT` (the message and `params.permissions` list the missing ones) |
| To change another user's account (password, name, enabled) you need `users.user.manage` and everything they hold, in every company they belong to: whoever sets the password gets their access. | `403 CANNOT_MANAGE_USER` |
| A company that has someone who can manage access (`users.access.manage`) can't be left with nobody: not by disabling them, their membership or their role, nor by a `DENY`. | `409 LAST_ACCESS_MANAGER` |

Other codes: `ROLE_NOT_FOUND` and `UNKNOWN_PERMISSION` (422, on `roles` / `overrides` / `permissions`), `NOT_A_BACK_OFFICE_PERMISSION` (422, on `permissions` / `overrides`: a `pos.*` permission, which only POS roles give, §13f; an `allPermissions` role holds none, and `GET /access/permissions` doesn't list them), `INVALID_VALUE` (an override that isn't `GRANT` or `DENY`), `ALREADY_EXISTS`, `RESERVED_USER`, `VERSION_CONFLICT` (409), `USER_NOT_FOUND` (404, `PUT /access/members/{userId}` for an unknown user).

**Across companies.** For someone who works in several companies, without switching `X-Company-Id` for each:

- `assign-role` gives the role with that code in each company listed, on top of the user's other roles there. Every company must have a role with that code.
- `copy-access` makes the user's roles (by code) and overrides in each company of `to` the same as in `from`, replacing what they had there. Every role code must exist in each target company. The user must be a member of `from`; whether each membership is enabled is not copied (a new one starts enabled).

Each runs as one transaction: one company refused, nothing is written. Instead of the permission in each company, an **install administrator** (someone holding `users.access.manage` in the SYSTEM company, id 1) may act in every company, and gives from what they hold there. The rules above apply in each company: what the change adds in a company must be held there (or, for an install administrator, in the SYSTEM company). The answer lists the user's membership in each company changed, by company id. The audit trail records the change in each company, as a `PUT` would.

| Refused | With |
| --- | --- |
| You hold neither the permission in that company nor `users.access.manage` in the SYSTEM company | `403 CANNOT_MANAGE_COMPANY` (the message names the company and the permission) |
| A company that doesn't exist | `422 COMPANY_NOT_FOUND` on `companies`, `from` or `to` |
| A company without the role code | `422 ROLE_NOT_FOUND` on `role` or `to` (`params.role`, `params.company`) |
| `to` includes `from` / the user isn't a member of `from` | `422 SAME_COMPANY` on `to` / `422 NOT_A_MEMBER` on `from` |

Changes made through these routes apply on the user's next request. Changes made with the `assign-role` command or in SQL take up to 5 minutes (`auth.permissions.cacheTtl`).

---

## 12b. Companies: creating one, adding setup profiles

Install administration (docs/ARCHITECTURE.md §34): requests in the **SYSTEM company** (`X-Company-Id: 1`) only. Anywhere else these routes answer `403 SYSTEM_COMPANY_REQUIRED`, whatever your roles hold there. In the SYSTEM company you need `system.company.create` (create) or `system.company.setUp` (add profiles); either lists the profiles.

A company starts from **setup profiles**: data shipped with the server that fills it. `base` is always applied (the `ADMINISTRATOR` role with every permission, units of measure, the base currency); today the others are `ca-tax` (Canadian sales taxes), `ca-accounts` (a small chart of accounts with the sales and inventory posting setup) `pos` (the POS accounts, setup, tender types, the till's reason codes and the CASHIER, SENIOR_CASHIER and SUPERVISOR POS roles; it requires `ca-accounts`, applied first) and `standard-roles` (ten back-office roles for any kind of business: CONTROLLER, ACCOUNTANT, AR_CLERK, SALES_REP, SALES_MANAGER, PRODUCT_MANAGER, INVENTORY_MANAGER, INVENTORY_CLERK, STORE_MANAGER, AUDITOR). A role a profile created is an ordinary role: change it with `/access/roles` like any other. Then `units-extended` (more units: metric and imperial, packaging, time), `store` (the site MAIN with its locations), `store-pos` (MAIN at the POS with the walk-in customer WALKIN; requires `store` and `pos`) and `warehouse` (the site WH with its locations). Three **bundles** have nothing of their own and only pull others in: `ca-services`, `ca-retail` and `ca-wholesale`. A profile only adds: what the company already has (by code) is skipped and listed in `skipped`.

```http
GET  /system/setup-profiles
  -> 200 {"data": [{"name": "base", "description": "...", "requires": [], "resources": ["roles", "units-of-measure"],
                    "alwaysApplied": true}, {"name": "ca-tax", ...}, ...]}

POST /system/companies        {"code": "DEMO", "description": "Demo inc.", "baseCurrencyCode": "CAD",
                               "defaultLanguage": "fr", "timeZone": "America/Toronto", "countryCode": "CA",
                               "profiles": ["ca-tax", "ca-accounts"]}
  -> 201 {"companyId": 5, "profiles": ["base", "ca-tax", "ca-accounts"], "created": ..., "skipped": [], "warnings": []}

POST /system/companies/5/apply-profiles   {"profiles": ["ca-accounts"]}
  -> 200 {"companyId": 5, "profiles": ["base", "ca-accounts"], "created": 0,
          "skipped": ["base/roles[0]: ADMINISTRATOR", "ca-accounts/gl-accounts[0]: 1010", ...], "warnings": []}
```

- `profiles` is optional on create (base only). Descriptions are in your language; the rows' texts in the company's `defaultLanguage`.
- **Everything or nothing**: one transaction. A refused row undoes the whole call, the company included.
- **Adding profiles only adds**: a row the company already has (same code, or its one sales / inventory setup) is skipped and listed in `skipped`, never changed. Applying a profile twice changes nothing.
- **A new company has no members.** Give its roles with `POST /access/users/{id}/assign-role` `{"role": "ADMINISTRATOR", "companies": [5]}` (§12, "Across companies"), to someone else: nobody gives themselves permissions, install administrators included.
- The company's settings (legal name, address, tax numbers, logo) are then edited in the company, `/company/companies/{id}` (§10).

| Refused | With |
| --- | --- |
| Not in the SYSTEM company | `403 SYSTEM_COMPANY_REQUIRED` |
| A company field (code format, ISO currency or country, language, time zone region, unknown field) | `422` on that field: `INVALID_FORMAT`, `UNKNOWN_CURRENCY`, `INVALID_VALUE`, `UNKNOWN_TIME_ZONE`, `UNKNOWN_FIELD` |
| A code already used | `422 ALREADY_EXISTS` on `code` |
| A profile that doesn't exist / `profiles` not a list of names | `422 UNKNOWN_PROFILE` / `INVALID_TYPE` on `profiles` |
| A profile row the server refuses | `422`, the field named after the row: `ca-tax/tax-rates[3].rate` |
| `apply-profiles` on the SYSTEM company / a company that doesn't exist | `422 NOT_A_WORKING_COMPANY` on `companyId` / `404` |

The first company of an install comes from the CLI (README): there is no user yet to call the API.

---

## 13. Sales invoices

A company's invoices (docs/ARCHITECTURE.md §28): saved as **drafts** at `/sales/invoices` (resource `salesInvoice`), then **posted**, which numbers them, freezes them, records them in the general ledger and moves them to `/sales/posted-invoices` (resource `postedSalesInvoice`, same id; see "Posted invoices" below). The Postman folder **Sales** walks through it; run Customers, Products and General ledger (a fiscal year) first.

### The posting setup

Which GL accounts invoices post to. One per company, a document like an invoice (one save, one version, one history): its lines give a product category its own revenue account.

| Method | Path | Body | Permission |
| --- | --- | --- | --- |
| `QUERY` | `/sales/setup` | a search (§6) | `sales.setup.read` (one row, or none) |
| `GET` | `/sales/setup/{id}`, `/sales/setup/new` | – | `sales.setup.read`, `.create` |
| `POST` | `/sales/setup` | the fields below + `categoryAccounts` | `sales.setup.create` |
| `PATCH` | `/sales/setup/{id}` | `version` + what changes | `sales.setup.update` |
| `POST` | `/sales/setup/calculate`, `/sales/setup/{id}/calculate` | a draft | `.create` / `.update`: warnings and errors, saves nothing |
| `DELETE` | `/sales/setup/{id}?version=` | – | `sales.setup.delete`: posting stops until a new setup exists |

| Field | Rules |
| --- | --- |
| `receivablesAccountId`, `revenueAccountId` | an account of the company that takes postings (not a heading, enabled); may stay empty |
| `gstAccountId`, `hstAccountId`, `qstAccountId`, `pstAccountId` | the same; only the kinds your invoices charge are needed |
| `categoryAccounts[]` | `{productCategoryId, revenueAccountId}`, each category once (`DUPLICATE_CATEGORY`) |
| `defaultLocationId` | where a new invoice's stock leaves from (§13b); optional. A location newly named must be enabled (`LOCATION_DISABLED`) and sell (`LOCATION_NOT_SELLABLE`) |
| `defaultPaymentDays` | 0 to 365, 30 when left out: the due date of an invoice to a customer without `paymentDays` |

A second setup is `409 SALES_SETUP_EXISTS`. Warnings, never refusals: an account of an unexpected type (`WRONG_ACCOUNT_TYPE`: receivables `ASSET`, revenue `REVENUE`, taxes `LIABILITY`), receivables open to manual entries (`NOT_A_CONTROL_ACCOUNT`).

### Drafts

| Method | Path | Body | Permission |
| --- | --- | --- | --- |
| `QUERY` | `/sales/invoices` | a search (§6) | `sales.invoice.read` |
| `GET` | `/sales/invoices/new` | – | `sales.invoice.create`: today's date, `DRAFT` |
| `GET` | `/sales/invoices/{id}`, `.../history` | – | `sales.invoice.read` (+ `audit.history.read`) |
| `POST` | `/sales/invoices` | the header + `lines` | `sales.invoice.create` |
| `PATCH` | `/sales/invoices/{id}` | `version` + what changes; `lines` replaces the lines (with an `id`: changed; without: added; left out: deleted) | `sales.invoice.update` |
| `POST` | `/sales/invoices/calculate`, `/sales/invoices/{id}/calculate` | a draft, any part missing | `.create` / `.update`: the draft computed (a new one with its defaults, `status` `DRAFT`, `kind` `INVOICE`, as `GET /new`), `warnings`, `errors`; saves nothing |
| `DELETE` | `/sales/invoices/{id}?version=` | – | `sales.invoice.delete` (drafts only) |

```json
POST /sales/invoices
{ "customerId": 4, "invoiceDate": "2026-01-15", "customerReference": "PO-4471",
  "lines": [ { "productId": 9, "quantity": "10" },
             { "description": "Labour", "quantity": "3", "unitPrice": "65" } ] }
```

**Left out, filled for you** (leave a field out to get it; sending null is `READ_ONLY`): `currencyId` and `placeOfSupply` from the customer (the place only for a Canadian address: `CA-QC`), `dueDate` the customer's `paymentDays` after the invoice date (else the setup's `defaultPaymentDays`, else 30), and per line the product's `description`, `unitOfMeasureId` (its sales unit), `unitPrice` (only when the product is priced in the invoice's currency, otherwise the warning `PRICE_IN_OTHER_CURRENCY`) and `taxCategoryCode` (`STANDARD` for a line with no product).

**Units** (ARCHITECTURE §33.17): a product line is in the unit it names, a sellable unit of the product (the stock unit or a sellable row of its `units`), else its sales unit. `unitQuantity` and `stockQuantity` (read-only) are that unit's ratio to the stock unit, copied when the unit is chosen and kept while the line keeps its product and unit; posting takes `quantity x stockQuantity / unitQuantity` out of stock. `listPrice`, and `unitPrice` when left out, are the product's price per its price unit converted to the line's unit, rounded to the cent once (0.85 / FBM is 4.53 a piece of "16 FBM = 3 UN"). Changing a line's unit without sending `unitPrice` prices it again in the new unit (its `priceOverrideReasonCode` is cleared); changing its product without naming a unit takes the new product's sales unit. Errors on `lines[i].unitOfMeasureId`, for a unit newly chosen: `NOT_A_PRODUCT_UNIT`, `NOT_SELLABLE`, `UNIT_DISABLED` (`code`); a line crediting an invoice line stays in that line's unit and ratio (`UNIT_AS_SOLD`). On `lines[i].quantity`: more decimals than the unit allows (`TOO_MANY_DECIMALS`, `scale`, `code`). A line with no product is free: any unit, 1 = 1.

**Computed** (read-only): each line's `lineNo`, `lineAmount` (quantity x price, rounded to the currency) and `taxAmount`; the header's `subtotal`, `gstAmount`, `hstAmount`, `qstAmount`, `pstAmount`, `taxTotal`, `total`. Every amount is in the invoice's currency; `/meta` says so (`currencyField`: `currencyId`, `invoice.currencyId` on the lines; `rounded`, §11). A discount is a negative line.

**Warnings, not errors, on a draft**: taxes that can't be computed yet (`PLACE_OF_SUPPLY_REQUIRED`, `TAX_RULE_NOT_FOUND` for a date before the seeded rates, an unknown jurisdiction), a disabled product (`PRODUCT_DISABLED`). The draft saves with no tax; posting refuses it.

**Errors**: `NO_LINES`, `DUE_BEFORE_INVOICE`, `CUSTOMER_DISABLED`, `UNKNOWN_TAX_CATEGORY` (on the line), `placeOfSupply` not like `CA-QC` (`INVALID_FORMAT`), and the field checks.

**Stock** (docs/ARCHITECTURE.md §30.8). An invoice's lines of `INVENTORY` products take their quantity out of **one location**, the header's `locationId`; services, non-inventory products and free text lines move nothing.
- A **new** invoice gets the setup's `defaultLocationId` (sent as null or left out alike); a later `PATCH` may change or clear it. `GET /new` shows it.
- A location newly named must be enabled (`LOCATION_DISABLED`) and, on an invoice, sell (`LOCATION_NOT_SELLABLE`: a defective or receiving shelf). An unknown one is `INVALID_REFERENCE`.
- An inventory line's quantity must be above zero (`lines[i].quantity: MUST_BE_POSITIVE`): stock comes back through a credit note. A negative line of a service is still allowed.
- No location while a line moves stock is the warning `locationId: LOCATION_REQUIRED` (an error when posting). An invoice with no inventory line needs none.

### Posting

`POST /sales/invoices/{id}/post`, body optional `{"version": n}` (refuses a stale view), permission `sales.invoice.post`. `_meta.actions` offers `post` on a draft to those who hold it, with its confirmation (the total in the invoice's currency). Selected drafts post with `POST /sales/invoices/post/bulk` (`{"ids": [...]}`, each as it stands, numbered in the order sent; see "Actions on selected rows"). The answer is the posted invoice as `GET` shows it:

- the invoice now lives at `/sales/posted-invoices/{id}` (same id, same line ids); `GET /sales/invoices/{id}` is `404` from then on;
- `status` `POSTED`, `invoiceNo` from the company's gapless series (`INV-000001`; edit it under `/numbering`, document type `sales.invoice`), `exchangeRate` (1 in the base currency), the `billTo*` copy of the customer's address, `postedAt`, `postedBy`, `journalEntryId`;
- the taxes and totals recalculated on the posting date's rates, frozen with each line's taxes per rate;
- the entry, in the base currency: receivables debited with the total, each revenue account (the category's, else the default) and each tax account credited. A foreign invoice is converted at the rate of its date and still balances to the cent;
- the stock: each inventory line leaves the location at its average cost (§13b), and the same entry debits cost of goods sold and credits inventory (the inventory setup's accounts, by product category). Each line then shows `inventoryEntryId` (its ledger entry) and `costAmount` (its cost in the base currency; read with `masterdata.product.field.cost.read`, as product costs);
- one sales register entry (below);
- read-only from then on: corrections are credit notes.

| Refusal | Why |
| --- | --- |
| `422` `NO_LINES`, `PLACE_OF_SUPPLY_REQUIRED`, `CUSTOMER_DISABLED` | what a draft may lack and an invoice may not |
| `409 TAX_RULE_NOT_FOUND` | no tax rule for the place, category and date |
| `409 TOTAL_NOT_POSITIVE` | a zero or negative total: a credit note's job |
| `409 SALES_SETUP_INCOMPLETE` | the setup lacks an account this invoice needs (named in `detail`) |
| `409 EXCHANGE_RATE_NOT_FOUND` | no rate of the invoice's currency on or before its date (§10) |
| `409 PERIOD_CLOSED` / `PERIOD_NOT_FOUND` | the invoice date's period |
| `409 JOURNAL_ENTRY_REFUSED` | the GL refused the entry (an account of the setup disabled since) |
| `422` `locationId`: `LOCATION_REQUIRED`, `LOCATION_DISABLED`, `LOCATION_NOT_SELLABLE`; `lines[i].quantity`: `MUST_BE_POSITIVE` | the stock's location, checked again; an inventory line of a negative quantity |
| `409 INVENTORY_SETUP_INCOMPLETE` | the inventory setup lacks the inventory or cost of goods sold account of a line's category (named in `detail`) |
| `409 INSUFFICIENT_STOCK` | the location blocks stock below zero (its policy, else the company's) and doesn't have the quantity |
| `409 NO_COST` | stock leaving a location with no average and a product with no `unitCost` |
| `409 NO_CREDIT_ACCOUNT` | an invoice (not a credit note) to a customer with no `creditLimit`; the customer number is in `detail` |
| `409 OVER_CREDIT_LIMIT` | what is open on the customer's ledger plus this invoice's total in the base currency is above their `creditLimit`; the amounts are in `detail` |
| `409 ALREADY_POSTED`, `VERSION_CONFLICT` | posted already (`current` is the posted invoice), or changed since you read it (`current` is the draft as it is now, whole) |

Any refusal changes nothing: the invoice stays a draft and its number isn't used. `NO_CREDIT_ACCOUNT` and `OVER_CREDIT_LIMIT` don't apply to a user holding `sales.invoice.overCreditLimit` (administrators do); two invoices of one customer posting at once are checked one after the other. A customer with invoices (drafts or posted) can't be deleted (`409 RECORD_LOCKED`): disable it.

### Credit notes

A credit note is a sales invoice with `"kind": "CREDIT_NOTE"` (chosen on creation, never changed; `INVOICE` by default): the same routes, permissions and `post` action, positive amounts, its own gapless series (`CN-000001`, document type `sales.credit-note`), and the mirror entry (receivables credited, sales and taxes debited). List them with `QUERY /sales/posted-invoices` (drafts: `/sales/invoices`) and `{"where": {"field": "kind", "op": "equals", "value": "CREDIT_NOTE"}}`.

```json
POST /sales/invoices
{ "kind": "CREDIT_NOTE", "creditedInvoiceId": 41, "invoiceDate": "2026-11-20",
  "lines": [ { "productId": 9, "quantity": "1" } ] }
```

**Crediting an invoice** (`creditedInvoiceId`): left out, the customer, currency and place of supply are the invoice's; taxes are at the invoice's date and the amount converts at its rate, so a full credit cancels it exactly. The invoice must be a posted one of the same customer, currency and place (`INVOICE_NOT_CREDITABLE`, on save as well as when posting; `CREDIT_CUSTOMER_MISMATCH`, `CREDIT_CURRENCY_MISMATCH`, `CREDIT_PLACE_MISMATCH`; `NOT_A_CREDIT_NOTE` on an invoice). Its posted credit notes may not credit more than its total: a warning on the draft, `409 CREDIT_EXCEEDS_INVOICE` when posting. The invoice shows what was credited (`creditedTotal`) and becomes `CANCELLED` once credited in full; its history says `CREDITED`.

A credit note naming no invoice (a goodwill credit) is computed and posted like an invoice, on its own date and rate.

**Stock coming back** (docs/ARCHITECTURE.md §30.8). A credit note's lines of `INVENTORY` products bring their quantity back to its `locationId`: the credited invoice's location by default (a new unlinked one: the setup's), any enabled location, a defective shelf included. Each line has `returnToStock` (default `true`); `false` credits money only (a price adjustment): nothing moves.
- **`creditedLineId`**: the line of the credited invoice this line gives back. Left out, the line takes its `productId`, `description`, `unitOfMeasureId`, `taxCategoryCode` and `unitPrice` (the price actually paid: its amount after every discount, over its quantity). Its stock comes back at the **cost it left at**, so the sale and the return net to zero in cost of goods sold; a line without one comes back at the location's average.
- **`creditKind`** (since 2026-12-17) on a line naming `creditedLineId`: `RETURN` (default: units given back) or `PRICE` (money only; `returnToStock` is then false). A `RETURN` line's `unitPrice` is the server's (sending another is `READ_ONLY`): of what remains of the invoice line, its share of the amount, the last units taking the rest, and its taxes are the invoice line's as charged, in proportion. A `PRICE` line takes the `unitPrice` given, its taxes in proportion. Not more than remains: the warning `lines[i].quantity: CREDIT_EXCEEDS_SOLD` (params `lineNo`, `remaining`) or `lines[i].unitPrice: CREDIT_EXCEEDS_LINE`, errors (`422`) when posting. `creditKind` without `creditedLineId`: `CREDITED_LINE_REQUIRED`; a discount on a `RETURN` line: `NOT_APPLICABLE`.
- Errors on `lines[i].creditedLineId`: `NOT_A_CREDIT_NOTE` (on an invoice), `CREDITED_INVOICE_REQUIRED` (no `creditedInvoiceId`), `NOT_A_LINE_OF_THE_INVOICE`, `CREDITED_LINE_OTHER_PRODUCT` (param `lineNo`).
- The entry mirrors the sale's: inventory debited, cost of goods sold credited.

```json
POST /sales/invoices
{ "kind": "CREDIT_NOTE", "creditedInvoiceId": 41, "invoiceDate": "2026-11-20",
  "lines": [ { "creditedLineId": 87, "quantity": "2" },
             { "creditedLineId": 88, "quantity": "1", "unitPrice": "5", "returnToStock": false } ] }
```

### Statistics (base currency)

Both need `sales.invoice.read` and answer in the company's base currency (`currency`), from the amounts each invoice and credit note was posted at. Net sales are invoices' revenue minus credit notes', excluding tax; drafts don't count.

- `GET /sales/reports/statistics?from=2026-12-01&to=2026-12-31`: `{from, to, currency, netSales, invoices, creditNotes}`. `to` before `from`: `422 BEFORE_FROM`.
- `GET /sales/reports/customer-statistics?customerId=12`: `{customerId, year, currency, salesThisYear, salesLastYear, postedInvoices, openDrafts, lastInvoiceDate}` (the calendar year of the company's today; `lastInvoiceDate` null when none). The customer's FactBox.

### Posted invoices

`/sales/posted-invoices` (resource `postedSalesInvoice`, permission `sales.invoice.read`): posted invoices and credit notes, read-only. `QUERY` (with `/export` and `/count`), `GET {id}` with its `lines`, `GET {id}/history`, the PDF (below) and the record action `reassignSalesStaff` (§13f). No `POST`, `PATCH` or `DELETE`; `_meta.locked` is `ALL`. The fields are the draft's plus what posting froze: `invoiceNo`, `creditedTotal`, `exchangeRate`, `baseSubtotal`, `baseTotal`, the `billTo*` address, `postedAt`, `postedBy`, `staffId`, `journalEntryId`, and on lines `inventoryEntryId` and `costAmount`. A draft has none of them. The history starts with the draft's own (created, updated), then posted, credited, reassigned.

### The sales register

`/sales/register` (resource `salesRegisterEntry`, permission `sales.register.read`): one entry per posting, what a customer sees as one transaction, read-only (`QUERY`, `/export`, `/count`, `GET {id}`, history). Back-office postings write one per invoice or credit note; the POS writes one per completed transaction (§13m).

- `entryDate`, `sourceType` (`SALES_INVOICE`, `POS_TRANSACTION`, later `SALES_ORDER`), `sourceId`, `sourceNo` (the invoice's number), `customerId`, `customerOrderId` and `customerOrderNo` (none yet), `siteId` (the location's site), `staffId` (who posted).
- The amounts in the base currency, **negative for a credit note**: `grossAmount` (lines before discounts), `discountAmount`, `netAmount` (before tax), `taxAmount`, `total`, `depositTaken`, `depositApplied`, `paidAmount`, `changeGiven`, `cashRounding`, `onAccount` (left owing: the total for a back-office invoice).
- `links`: what it posted, each `{lineNo, kind, targetId, targetNo}`: `INVOICE` or `CREDIT_NOTE` (a posted invoice's id and number), `GL_ENTRY` (the journal entry's id and number), `CUSTOMER_LEDGER_ENTRY` (the entry's id, its document's number); later `STORED_VALUE_ENTRY`. A back-office posting has three links; a POS transaction five (§13m).

### The customer ledger

`/sales/customer-ledger` (resource `customerLedgerEntry`, permission `sales.customerLedger.read`): what each customer owes, one entry per document, read-only (`QUERY`, `/export`, `/count`, `GET {id}`) but for the record actions `apply` and `unapply` (below). Statements and the ageing: below, after Payments.

- `customerId`, `entryDate`, `dueDate` (an invoice's due date; any other entry's own date), `entryType` (`INVOICE`, `CREDIT_NOTE`, `PAYMENT`, `REFUND`, `PAYMENT_REVERSAL`), `amount` (base currency, signed: an invoice, a refund and a reversal positive, a credit note and a payment negative), `openAmount` (what is still open of it), `sourceType` and `sourceId` (`SALES_INVOICE` and the posted invoice's id, `POS_TRANSACTION` and the cart's, or `SALES_PAYMENT` and the payment's), `sourceNo`, `customerOrderId` (none yet), `appliedToEntryId` (what it was applied to when it was written; the applications below say what holds now).
- A credit note is applied to its invoice's entry: both open amounts go down by what it credits. A POS payment is applied to its invoice: nothing stays open.
- Open entries: `{"where": {"field": "openAmount", "op": "notEquals", "value": 0}}`.
- FactBoxes on an entry: `appliedTo` (its applications) and `appliedFrom` (the entries applied to it).

**Applications** (since 7b1, V28): `/sales/customer-ledger-applications` (resource `customerLedgerApplication`, permission `sales.customerLedger.read`, read-only: `QUERY`, `/export`, `/count`, `GET {id}`): one row each time an entry settles another. `customerId`, `entryId` (the entry applied: a payment, a credit note, a refund), `appliedToEntryId` (the one it settles), `amount` (what it settled of each, above zero), `applicationDate`, and once undone `unappliedAt` and `unappliedBy` (the row stays). V28 wrote one for each application made before it. In force: `{"field": "unappliedAt", "op": "isNull", "value": true}`.

- `POST /sales/customer-ledger/{id}/apply` (permission `sales.customerLedger.apply`, record action `apply`, offered while the entry has something open): the entry settles the customer's entries open the other way. Without a body, the oldest due date first (then the oldest entry), as far as it has open. With `{"applications": [{"entryId": 12, "amount": "60.00"}]}`, exactly those (see the payment's `applications` below for the checks). An invoice can be applied to open credits the same way. Answers the entry. `409 NOTHING_OPEN` (nothing left on it), `409 NOTHING_TO_SETTLE` (no body, and nothing open the other way).
- `POST /sales/customer-ledger/{id}/unapply` (same permission, record action `unapply`, offered once something of it is settled): undoes every application in force with the entry on either side; both sides have their open amounts back. Answers the entry. `409 NOTHING_APPLIED`.
- `POST /sales/customer-ledger-applications/{id}/unapply` (same permission, record action `unapply` while in force): undoes that one. Answers the application. `409 ALREADY_UNAPPLIED`.
- A reversed payment stays applied to its reversal: undoing that is `409 ENTRY_REVERSED`. Nothing here touches the GL or the balance: both entries are receivables.

**A customer's balance**: `GET /sales/reports/customer-balance?customerId=` (report `salesCustomerBalance`, permission `sales.customerLedger.read`; `404` for no live customer), in the base currency: `balance` (the open amounts added up, owed above zero), `creditLimit` and `available` (the limit less the balance, below zero when over; both null without a limit), `overdue` (owed past its due date, as of today), `oldestDueDate`, `openEntries`, `paymentDays` (the customer's, else the setup's), `currency`. A FactBox on the customer and on invoices (`customerBalance`); `balance` and `openEntries` drill down to the open entries.

### Payments (since 7b1, V28)

`/sales/payments` (resource `salesPayment`, permission `sales.payment.read`): payments received in the back office. A payment is **posted as it is created**: never a draft, never changed or deleted (`_meta.locked` is `ALL`, no `PATCH` or `DELETE`); a mistake or a bounced cheque is reversed. In the base currency, as the customer ledger is. `QUERY` (with `/export` and `/count`), `GET {id}`, `GET /new` (`paymentDate` the work date), `GET {id}/history` (`POSTED`, `REVERSED`). A FactBox `applications` lists what it settles; its journal entries have a Navigate back to it (source `sales.payment`).

- `paymentNo` (`PAY-000001`, gapless, series `PAY` of document type `sales.payment`), `status` (`POSTED`, `REVERSED`), `customerId`, `paymentDate`, `paymentMethodId`, `amount` (above zero), `reference` (a cheque's number, max 50), `notes` (max 255), `journalEntryId`, `ledgerEntryId` (its `PAYMENT` entry: its `openAmount` is what the payment hasn't settled), `reversalDate`, `reversalReason`, `reversalJournalEntryId`, `reversedAt`, `reversedBy`. `createdAt` / `createdBy` are its posting.

`POST /sales/payments` (permission `sales.payment.post`; `Idempotency-Key` honoured: a retry answers `201` with the first payment and `Idempotent-Replayed: true`, another body with the same key is `409 IDEMPOTENCY_KEY_REUSED`):

```json
{"customerId": 4, "paymentDate": "2026-12-01", "paymentMethodId": 1, "amount": "400.00", "reference": "CHQ 1234",
 "applications": [{"entryId": 31, "amount": "229.95"}]}
```

- `paymentDate` left out: the work date. In one transaction: the number, the payment, the GL entry (debit the method's account, credit the setup's receivables, on the payment's date), the customer ledger's `PAYMENT` entry, then what it settles. Answers `201` with the payment and a `Location`.
- **What it settles**: `applications` left out (or null), the customer's open entries the oldest due date first, as far as the amount goes. A list, exactly those: each `{entryId, amount}`, the amount above zero and at most what the entry has open. `[]`: nothing, all of it stays open. What isn't settled stays open on the payment's entry, a credit on the account (the balance goes below zero), applied later with `apply`.
- Refusals, before any number is taken: `422` on `customerId` (`REQUIRED`, `INVALID_REFERENCE`), `paymentMethodId` (`REQUIRED`, `INVALID_REFERENCE`, `DISABLED`), `amount` (`REQUIRED`, `TOO_SMALL`, `TOO_MANY_DECIMALS` past the base currency's), `reference` / `notes` (`TOO_LONG`), an unknown field (`UNKNOWN_FIELD`); `applications[i].entryId` (`REQUIRED`, `INVALID_REFERENCE`, `ENTRY_OTHER_CUSTOMER`, `APPLIED_TWICE`, `NOTHING_TO_SETTLE`: open the same way or not at all), `applications[i].amount` (`REQUIRED`, `TOO_SMALL`, `TOO_MANY_DECIMALS`, `OVER_OPEN_AMOUNT` with `open`), `applications` (`OVER_AVAILABLE` with `available` and `total`: more than the payment). `409 SALES_SETUP_INCOMPLETE` (no receivables account), `409 JOURNAL_ENTRY_REFUSED`, `409 PERIOD_CLOSED`. A customer who doesn't buy on account may still pay; a disabled customer too.

`POST /sales/payments/{id}/reverse` (permission `sales.payment.reverse`, record action `reverse` while `POSTED`, confirmed, parameters `reversalDate` (the work date by default) and `reason`), body optional: `{"version": 0, "reversalDate": "2026-12-05", "reason": "NSF"}`. Undoes the payment's applications (what it paid is owed again), posts the mirror of its GL entry on that date (linked as its reversal), writes a `PAYMENT_REVERSAL` entry of the amount applied to the payment's (both settled), and marks it `REVERSED`. Answers the payment. `422 reversalDate: BEFORE_PAYMENT`, `409 PAYMENT_ALREADY_REVERSED`, `409 VERSION_CONFLICT` (with `current`), `409 PERIOD_CLOSED`.

**Payment methods**: `/sales/payment-methods` (resource `paymentMethod`, permissions `sales.paymentMethod.read`, `.create`, `.update`, `.delete`): `code` (unique, `[A-Z][A-Z0-9_-]`, max 20), `name`, `glAccountId` (required: what a payment by it debits; an account that takes postings, else `HEADING_ACCOUNT` / `ACCOUNT_DISABLED`), `sortOrder`, `isEnabled`. The `ca-accounts` profile adds `CHEQUE` and `TRANSFER`, both to the bank (1010). The till's tenders are the POS's own (§13j).

### Statements and the ageing (since 7b2)

Both read the customer ledger (permission `sales.customerLedger.read`), in the base currency. Two reports (§23.11 of ARCHITECTURE: `/meta`, the generic page, `/export?format=csv|xlsx|pdf`), and the statement as a PDF for the customer.

**A customer's statement**: `GET /sales/reports/customer-statement?customerId=4&from=2026-11-01&to=2026-11-30` (report `salesCustomerStatement`). `to` left out: the work date; `from` left out: the first of `to`'s month. `404` for no live customer; `422 to: BEFORE_FROM`.

```json
{"customerId": 4, "customerNo": "CA000004", "customerName": "Bois Nord", "language": "fr",
 "from": "2026-11-01", "to": "2026-11-30", "currency": "CAD", "opening": "229.95", "closing": "294.93",
 "lines": [
   {"entryId": 31, "entryDate": "2026-11-20", "entryType": "INVOICE", "sourceNo": "INV-000031",
    "description": "Facture INV-000031", "dueDate": "2026-12-20", "charge": "114.98", "credit": null, "balance": "344.93"},
   {"entryId": 33, "entryDate": "2026-11-25", "entryType": "PAYMENT", "sourceNo": "PAY-000007",
    "description": "Paiement PAY-000007", "dueDate": null, "charge": null, "credit": "50.00", "balance": "294.93"}],
 "totals": {"charges": "114.98", "credits": "50.00"},
 "ageing": {"current": "114.98", "days1To30": "179.95", "days31To60": "0", "days61To90": "0", "over90": "0", "total": "294.93"}}
```

- `opening`: what the customer owed before `from` (their entries dated before it). `lines`: every ledger entry dated in the period, by date then id, each with the balance after it; `charge` what adds to the balance, `credit` what takes away (above zero); `dueDate` on invoices only. A reversed payment and its `PAYMENT_REVERSAL` are both lines (the reversal's `sourceNo` is the payment's). What settled what (applications) isn't a line: it doesn't change a balance. `description` is in your language. `closing` is the last balance; `ageing` is what was open at the end of `to` (below), and adds up to `closing`.
- `language`: the customer's own, else the company's: what their PDF prints in.
- A line opens its ledger entry (the row's drill-down), which opens its document.

**The ageing**: `GET /sales/reports/ageing?asOf=2026-11-30&customerId=` (report `salesAgeing`; `asOf` left out: the work date; `customerId` optional). One row per customer with something open at the end of `asOf`, by customer number: `{customerId, customerNo, customerName, buckets: {current, days1To30, days31To60, days61To90, over90, total}}`, and `totals` (the same six, every row added up), `asOf`, `currency`.

- **By due date**: an amount due on `asOf` or later is `current` (not yet due); then days past due. A credit left open (a payment not applied) ages by its own date, so the buckets always add up to the balance.
- **As of the day, rebuilt**: what was open then, from the entries dated up to `asOf` and the applications in force that day (from their `applicationDate`, until undone). An application made or undone later doesn't change a past ageing; a payment reversed later but dated earlier counts as reversed from its `reversalDate`. Its `total` is the customer's balance that day, so the ageing at a month's end ties to the receivables account that day, and keeps its figures.
- A row opens the customer's statement with `to` = `asOf` (from the first of that month).

**The statement as a PDF** (in the customer's language: theirs, else the company's; `?language=fr|en` or `"language"` to override; inline unless `?download=true`):

- `GET /sales/reports/customer-statement/pdf?customerId=4&from=2026-11-01&to=2026-11-30`: the company's header, the customer's name and address, the period, the opening balance, the lines, the closing balance and the ageing with the amount due. File name `Relevé de compte CA000004 2026-11-30.pdf` (`Statement of account ...` in English). `404` for no live customer, `422 language: INVALID_VALUE`.
- `POST /sales/reports/customer-statement/pdf/bulk` `{"ids"?: [4, 9], "from"?: "2026-11-01", "to"?: "2026-11-30", "offset"?: 0, "language"?: "en"}`: several statements in one PDF, each rendered on its own (its language, its own page numbers), in order. File name `Relevés de compte 2026-12-19.pdf` (one statement keeps its own).
  - With `ids` (at most 30, `422 ids: TOO_MANY_IDS`): those customers; an id that is no live customer is left out and named in `X-Skipped-Ids` (`999:NOT_FOUND`).
  - **Without `ids`: every customer whose balance at the end of `to` isn't zero** (a credit balance included), by customer number, 30 from `offset` (default 0). When more follow, the answer has `X-Next-Offset: 30`: send the same body with that `offset`, until the header is absent.
  - `404 NOTHING_TO_PRINT` when nothing is left to print; `422` on `from` / `to` (`INVALID_VALUE`, `BEFORE_FROM`), `offset`, `language`; `503 PDF_UNAVAILABLE` fails it whole.

### Printing

`GET /sales/posted-invoices/{id}/pdf` and, for a draft, `GET /sales/invoices/{id}/pdf` (`sales.invoice.read`; `/meta` says `can.print` on both resources): the invoice or credit note as a PDF, `Content-Disposition: inline` with its name (`Facture INV-000123.pdf`, `Note de crédit CN-000004.pdf`); `?download=true` for `attachment`. In your language; `?language=fr|en` prints in the other one (an English customer's invoice), anything else is `422 INVALID_VALUE` on `language`.

`POST /sales/posted-invoices/pdf/bulk` and `POST /sales/invoices/pdf/bulk` (same permission; `/meta` gives `printBulk: {path, max}` on every resource that prints): selected invoices and credit notes in **one PDF**, in the order sent, each with its own pages and page numbers. Body `{"ids": [12, 13], "language": "en"}` (`language` optional, as above), `?download=true` as above. File name: the document's own for one, else the resource's name and the date (`Factures de vente comptabilisées 2026-12-05.pdf`). At most `printBulk.max` (30) ids: `422 TOO_MANY_IDS`. An id that can't be printed (gone, not yours) is left out and named in the `X-Skipped-Ids` header (`13:NOT_FOUND, 14:NOT_FOUND`); none left is `404 NOTHING_TO_PRINT`. `503 PDF_UNAVAILABLE` fails the whole print.
- The page: the company's logo, legal name, address, phone, email and GST/QST numbers (its print settings, §10); the dates, customer, its reference, the credited invoice and the currency; who is billed; the lines; the subtotal, each tax that isn't zero and the total; the notes.
- Who is billed is what the invoice froze at posting (`billTo*`). A draft has none yet, so it shows the customer's current name and address, and `BROUILLON` across every page; a cancelled invoice prints `ANNULÉE`. Neither can pass for an issued invoice.
- `503 PDF_UNAVAILABLE` when the PDF service is down.

---

### Sales orders (since 2026-12-23, V36)

Back-office sales orders (docs/ARCHITECTURE.md §33.8, §33.15 step 9b): a customer, **one source location**, lines priced as an invoice's. Permission prefix `sales.salesOrder` (`.read`, `.create`, `.update`, `.delete`). The generic document routes (§23.8 of the architecture) under `/sales/orders`: `QUERY`, `GET /new`, `GET /{id}`, `POST`, `PATCH /{id}`, `POST /calculate`, `POST /{id}/calculate`, `DELETE /{id}?version=N`, `GET /{id}/history`.

- **Fields as an invoice's** (header and lines, same names and same rules: §13 above), except: `orderNo` (read only, `SO-000001`, taken when the order is first saved: a calculation or a refused save takes none; series `SO` of document type `sales.order`, gaps allowed), `orderDate` (left out on a new order: the work date; its prices and taxes are that day's), `requestedDate` (optional, informative), `locationId` (**required**; a new order takes the sales setup's default location; newly named, it must be enabled and sellable), `status` (`OPEN`). No `kind`, `dueDate`, credited invoice or credited lines, no `returnToStock`, `priceDate`.
- **Reserved when saved**: each save says what the order's inventory lines want at its location, in the stock unit (quantity x `stockQuantity` / `unitQuantity`); deleting the order releases them. The job decides within a minute (§13c "Reservations"); services and lines without a product reserve nothing. The order's place in the queue is when it was taken, so changing it keeps its place.
- `GET /sales/orders/{id}/reservations` (`sales.salesOrder.read`): `{"lines": [{lineId, productId, locationId, quantity, reserved, backorder, status}]}`, one per inventory line in line order, quantities in the stock unit, `status` `PENDING` (show "waiting": saved since the job's last run), `RESERVED` or `BACKORDERED`. 404 `NOT_FOUND` for an order that is gone.
- **Posting** (since 2026-12-23, V37): `POST /sales/orders/{id}/post` (`sales.salesOrder.post`), body optional: `{"version": N, "lineIds": [...], "postingDate": "YYYY-MM-DD"}`; left out, every line not posted yet, on the work date. It creates and posts one invoice of those lines, **each line whole** (no partial quantities), at the order's prices and discounts, taxed on the posting date, with its stock, the GL, the customer ledger, the credit check and a register entry of the order (`SALES_ORDER`). Answer `200 {"invoiceId", "invoiceNo", "total", "lineIds", "order"}`, the order as it now is. Each order line shows `postedInvoiceId`, `postedInvoiceLineId`, `postedAt`. Refusals: `409 ORDER_NOT_OPEN`, `VERSION_CONFLICT` (with `current`), `NOTHING_TO_POST`; `422 lineIds[k]` `NOT_A_LINE_OF_THE_ORDER` or `LINE_ALREADY_POSTED`; the invoice posting's own (`INSUFFICIENT_STOCK`, `SALES_SETUP_INCOMPLETE`, `NO_CREDIT_ACCOUNT` and `OVER_CREDIT_LIMIT` without `sales.invoice.overCreditLimit`...) on the order's `lines[i]` paths. The record action `post` is in `_meta.actions` of an open order.
- **Once a line has posted, the order is read only** (`409 RECORD_LOCKED` on PATCH and DELETE): what is left is posted later, or closed (step 9b3). Each invoice rounds its own taxes, so the invoices of an order posted in parts may total a cent away from the order's total.
- **Done orders** (since 2026-12-23, V38): an order moves to `/sales/posted-orders` (read only, `sales.salesOrder.read`: `QUERY`, `GET /{id}`, `GET /{id}/history`), keeping its id and its lines', when its last line posts (`status` `POSTED`; the post answer has `"done": true` and the order as it is there) or when it is closed. `/sales/orders/{id}` then answers `404`. The posted order adds `completedAt`, `completedBy` and `closeReason`.
- **Closing**: `POST /sales/orders/{id}/close` (`sales.salesOrder.close`), body optional `{"version": N, "reason": "..."}` (at most 255 characters, `422 reason TOO_LONG`). The order becomes `CLOSED` with whatever is not posted (those lines keep `postedInvoiceId` null) and their reservations are released. Answer `200`: the order from `/sales/posted-orders`. Refusals: `409 ORDER_NOT_OPEN`, `VERSION_CONFLICT` (with `current`); `404` for an order already done. The record action `close` is in `_meta.actions` of an open order. An order never posted may be closed too, to keep it rather than delete it.

## 13b. Inventory: setup and journals

Opening balances and stock corrections (docs/ARCHITECTURE.md §30.8, §30.9): an **inventory journal** is saved as a draft, then **posted**, which numbers it, moves the stock and records its value in the general ledger. Run Products, Sites and locations (§5) and General ledger (a fiscal year) first.

### The inventory setup

Which GL accounts stock posts to, and what a location with no negative stock policy of its own does. One per company, a document like the sales setup (§13): its lines give a product category its own accounts.

| Method | Path | Body | Permission |
| --- | --- | --- | --- |
| `QUERY` | `/inventory/setup` | a search (§6) | `inventory.setup.read` (one row, or none) |
| `GET` | `/inventory/setup/{id}`, `/inventory/setup/new` | – | `inventory.setup.read`, `.create` |
| `POST` | `/inventory/setup` | the fields below + `categoryAccounts` | `inventory.setup.create` |
| `PATCH` | `/inventory/setup/{id}` | `version` + what changes | `inventory.setup.update` |
| `POST` | `/inventory/setup/calculate`, `/inventory/setup/{id}/calculate` | a draft | `.create` / `.update`: warnings and errors, saves nothing |
| `DELETE` | `/inventory/setup/{id}?version=` | – | `inventory.setup.delete`: journals stop posting until a new setup exists |

| Field | Rules |
| --- | --- |
| `inventoryAccountId` | the value of stock: an account that takes postings (not a heading, enabled); may stay empty |
| `cogsAccountId` | cost of goods sold: sales (later), and the difference when stock comes in to fill stock sold below zero |
| `adjustmentAccountId` | the other side of an `ADJUSTMENT` line |
| `openingAccountId` | the other side of an `OPENING` line (opening balance equity) |
| `negativePolicy` | `ALLOW`, `WARN` (default), `BLOCK`: stock below zero at a location whose own `negativePolicy` is null |
| `categoryAccounts[]` | `{productCategoryId, inventoryAccountId, cogsAccountId, adjustmentAccountId}`, each account optional (empty: the setup's), each category once (`DUPLICATE_CATEGORY`) |

A second setup is `409 INVENTORY_SETUP_EXISTS`. Warnings, never refusals: an account of an unexpected type (`WRONG_ACCOUNT_TYPE`: inventory `ASSET`, cost of goods sold and adjustments `EXPENSE`, opening `EQUITY`), an inventory account open to manual entries (`NOT_A_CONTROL_ACCOUNT`).

### Journals

| Method | Path | Body | Permission |
| --- | --- | --- | --- |
| `QUERY` | `/inventory/journals` | a search (§6) | `inventory.journal.read` |
| `GET` | `/inventory/journals/new` | – | `inventory.journal.create`: the work date, `DRAFT` |
| `GET` | `/inventory/journals/{id}`, `.../history` | – | `inventory.journal.read` (+ `audit.history.read`) |
| `POST` | `/inventory/journals` | the header + `lines` | `inventory.journal.create` |
| `PATCH` | `/inventory/journals/{id}` | `version` + what changes; `lines` replaces the lines, as an invoice's | `inventory.journal.update` |
| `POST` | `/inventory/journals/calculate`, `/inventory/journals/{id}/calculate` | a draft | `.create` / `.update`: the draft, `warnings`, `errors`; saves nothing |
| `DELETE` | `/inventory/journals/{id}?version=` | – | `inventory.journal.delete` (drafts only) |

```json
POST /inventory/journals
{ "postingDate": "2026-12-01", "description": "Opening count",
  "lines": [ { "lineType": "OPENING", "productId": 9, "locationId": 3, "quantity": "120", "unitCost": "4.25" },
             { "lineType": "ADJUSTMENT", "productId": 12, "locationId": 3, "quantity": "-2", "reasonCode": "BROKEN" } ] }
```

| Line field | Rules |
| --- | --- |
| `lineType` | `OPENING` (incoming only) or `ADJUSTMENT` (default; either way) |
| `productId` | an `INVENTORY` product of your company (`NOT_AN_INVENTORY_PRODUCT`) |
| `locationId` | an enabled location of your company (`LOCATION_DISABLED`) |
| `unitOfMeasureId` | any unit the product is counted in, the stock unit or one of its `units`, sellable or not (`NOT_A_PRODUCT_UNIT`; a disabled unit: `UNIT_DISABLED`). Left out: the stock unit. Read-only beside it: `unitQuantity` and `stockQuantity`, the unit's ratio to the stock unit when the line took the unit, kept while the line keeps its product and unit |
| `quantity` | signed, in the line's unit, 4 decimals whatever the unit's `decimals` (a journal may correct half a piece): above zero brings stock in; not zero, nor less than 0.0001 of the stock unit once converted (`ZERO`); above zero on an `OPENING` line (`MUST_BE_POSITIVE`) |
| `unitCost` | incoming lines only (`NOT_INCOMING`), ≥ 0, 6 decimals, base currency, **per one of the line's unit** (2 `BDL` at 400.00 is 400.00 a bundle). Left out: the location's average cost, else the product's `unitCost` (else posting is `409 NO_COST`) |
| `reasonCode` | optional, max 50 |

**Computed**: each line's `lineNo`, `unitQuantity` and `stockQuantity`. Posting moves `quantity × stockQuantity / unitQuantity` of the stock unit (4 decimals) at `unitCost × unitQuantity / stockQuantity` (6 decimals): 2 bundles of 208 pieces at 400.00 move 416 pieces at 1.923077, `amount` 800.00. At posting: each line's `amount` (the value it moved, signed, base currency) and `entryId` (its ledger entry), the header's `totalValue`.

**Warnings while editing**: a line that takes stock below zero as things stand (the journal's earlier lines counted, in the stock unit; `onHand` in `params` is in the stock unit): `NEGATIVE_STOCK` on its `quantity`, or `INSUFFICIENT_STOCK` where the location (or, with none of its own, the company) blocks it, which posting will refuse.

### Posting a journal

`POST /inventory/journals/{id}/post`, body optional `{"version": n}`, permission `inventory.journal.post`; `_meta.actions` offers `post` on a draft, and `POST /inventory/journals/post/bulk` posts selected drafts, as invoices (§13). The answer is the posted journal:

- `status` `POSTED`, `journalNo` from the company's gapless series (`IJ-000001`, document type `inventory.journal`), `postedAt`, `postedBy`, `journalEntryId`;
- the stock moved: outgoing stock at the location's average cost, incoming at the line's cost;
- one GL entry: each line's value to the inventory account (its category's, else the setup's) against the opening or adjustment account. Stock coming in where stock was sold below zero also moves the difference between what that stock was costed at and what it cost to cost of goods sold. A journal that moved no value (everything at a zero cost) posts no entry: `journalEntryId` stays null;
- locked whole from then on (`409 RECORD_LOCKED`). A mistake is corrected by another journal.

| Refusal | Why |
| --- | --- |
| `422` `NO_LINES`, and the line checks above as `lines[i].field` | |
| `409 INSUFFICIENT_STOCK` | a line takes stock below zero where that is blocked (the product, what is on hand and what was asked in `detail`) |
| `409 NO_COST` | outgoing or incoming stock with no cost: no average at the location, no `unitCost` on the product |
| `409 INVENTORY_SETUP_INCOMPLETE` | the setup lacks an account this journal needs (named in `detail`) |
| `409 PERIOD_CLOSED` / `PERIOD_NOT_FOUND` | the posting date's period |
| `409 JOURNAL_ENTRY_REFUSED` | the GL refused the entry (an account of the setup disabled since) |
| `409 ALREADY_POSTED`, `VERSION_CONFLICT` | posted already, or changed since you read it: `current` is the journal as it is now |

Any refusal changes nothing: no stock moves, the journal stays a draft and its number isn't used.

---

## 13c. Inventory: availability

What each product has at each site and, when that isn't enough, when more can be there (docs/ARCHITECTURE.md §30.5, §30.6): what the POS asks before promising an item. Run §13b first so there is stock, and give the product a product site (§5) with a lead time to see an ETA.

`GET /inventory/availability?productIds=12,15&siteId=2&quantity=3`, permission `inventory.availability.read`.

| Parameter | Rules |
| --- | --- |
| `productIds` | required: `INVENTORY` products of your company, comma-separated or repeated (`productIds=12&productIds=15`), each once, at most 200 |
| `siteId` | optional: one site (answered even if disabled); left out, every enabled site |
| `quantity` | optional, default 1, above zero, 4 decimals: what is asked of each product |

```json
{ "workDate": "2026-12-01",
  "data": [
    { "productId": 12, "productNo": "DRILL", "siteId": 2, "siteCode": "MTL", "quantity": "3",
      "onHand": "4", "reserved": "1", "available": "3", "incoming": "0", "isAvailable": true, "eta": null },
    { "productId": 15, "productNo": "BITS", "siteId": 2, "siteCode": "MTL", "quantity": "3",
      "onHand": "0", "reserved": "0", "available": "0", "incoming": "0", "isAvailable": false,
      "eta": { "date": "2026-12-03", "source": "TRANSFER", "fromSiteId": 1, "fromSiteCode": "WH" } } ] }
```

- One row per product (in the order asked) and site (by code). Quantities in the product's base unit.
- A site holds what its **enabled, sellable** locations hold: not a defective shelf, not a disabled location. `available` is `onHand` less `reserved`; it is below zero when stock was sold below zero.
- `reserved` is what orders hold at those locations (below); `incoming` is 0 until transfers and purchasing exist.
- `eta` is null when the quantity is available, or when nothing says when it arrives. Otherwise, from the product site at that site, from your **work date** (§3):
  - `MANUAL`: its expected restock date, until that date is past;
  - `LEAD_TIME`: bought there, the work date plus its lead time;
  - `TRANSFER`: brought from another site (`fromSiteId`), the work date plus the trip when that site has the quantity, else that site's own ETA plus the trip.
- The answer reads without locks: it can change before a sale posts.

| Refusal | Why |
| --- | --- |
| `422` `productIds` `REQUIRED`, `TOO_MANY` | none, or more than 200 |
| `422` `productIds[i]` `DUPLICATE_PRODUCT`, `NOT_FOUND`, `NOT_AN_INVENTORY_PRODUCT` | asked twice, not yours, a service or non-inventory product |
| `422` `quantity` `MUST_BE_POSITIVE` (or more than 4 decimals), `siteId` `NOT_FOUND` | |
| `400 INVALID_PARAMETER` | a value that isn't a number |

Modules in the server (the POS) call `InventoryApi.availability` instead, with a quantity per product.

---

### Reservations (since 2026-12-23, V35)

What orders want and hold (docs/ARCHITECTURE.md §30.5). Documents say what their lines want as they are saved (sales orders from step 9b); a server job (`inventory.reservations.allocate`, every minute) decides what each line holds. Both lists are read-only, permission `inventory.reservation.read`.

`QUERY /inventory/demands`, `GET /inventory/demands/{id}`: one row per document line wanting stock.

| Field | Meaning |
| --- | --- |
| `demandType`, `demandId`, `demandNo`, `demandLineId` | the document and its line |
| `productId`, `locationId` | what it wants, and where |
| `quantity` | what it still wants, base unit |
| `orderedAt` | the order's date: the oldest order is served first |
| `status` | `PENDING` (new or changed: waiting for the job, at most a minute), `RESERVED` (holds all it wants), `BACKORDERED` (holds less, maybe nothing) |
| `allocatedAt` | when the job last decided for it |

`QUERY /inventory/reservations`, `GET /inventory/reservations/{id}`: what a line holds of one supply. A line may have several rows (later: stock on hand, a transfer, a purchase on its way).

| Field | Meaning |
| --- | --- |
| `demandType`, `demandId`, `demandLineId` | the document's line |
| `productId`, `locationId` | what is held, and where |
| `supplyType`, `supplyId` | `ON_HAND` and the location's id (the only supply for now) |
| `quantity` | what it holds, base unit |

- A line's backorder is what it wants less what it holds. It gets what comes in at a later run, oldest order first; a line never takes what another holds.
- A line wanting less, or gone, gives its stock back at the job's next run.
- A sale that isn't for an order (cash and carry) may take stock orders hold: its answer carries a `RESERVED_STOCK_TAKEN` warning with the quantity, and the next run takes it from the newest orders.

## 13d. Pricing: price history and price changes

A product's price is kept by date (docs/ARCHITECTURE.md §32). The price given when the product is created is its first price; after that, `unitAmount` and `currencyId` can't be patched (`422 READ_ONLY`): a **price change** sets new prices from a date on.

**History**: `QUERY /pricing/prices` (permission `pricing.price.read`), newest first:

```json
{ "where": { "field": "productId", "op": "equals", "value": 12 } }
```

Each row: `priceType` (`REGULAR`), `unitPrice`, `priceUnitId` (the unit the price is per: the product's price unit, ARCHITECTURE §33.17), `startsOn`, `endsOn` (null: still in force), `sourceType` (`INITIAL` or `PRICE_CHANGE`), `sourceId` (the price change).

**A price change** (document routes at `/pricing/price-changes`, permissions `pricing.priceChange.read` / `.create` / `.update` / `.delete`):

```json
POST /pricing/price-changes
{ "effectiveDate": "2026-12-15", "description": "Supplier list 2027",
  "lines": [ { "productId": 12, "newPrice": "27.99" }, { "productId": 15, "newPrice": "4.49" } ] }
```

- Each line comes back with `priceUnitId` (the product's price unit: `newPrice` and `currentPrice` are per one of it), `currentPrice` (the price on that date as things stand, approved changes included), `changePercent`, `unitCost` (per the product's **stock** unit, as the product holds it) and `marginPercent` (against the cost converted to the price unit: 4.00 a piece is 0.75 a board foot for "16 FBM = 3 UN"). Warnings: `DATE_IN_PAST`, `BELOW_COST` (also against the cost per the price unit; to who may read costs, `params` `unitCost` per the price unit and its `code`), `NO_CHANGE`, `PRODUCT_DISABLED`.
- Refused on save: `lines` `NO_LINES`, `lines[i].productId` `DUPLICATE_PRODUCT`.
- **Approve**: `POST /pricing/price-changes/{id}/approve` (`{"version": n}` optional; permission `pricing.priceChange.approve`). The change gets its number (`PC-000001`) and is locked. Dated today, it applies at once (`status` `APPLIED`, the products' `unitAmount` updated); dated later, the job `pricing.apply-price-changes` applies it on that date (it runs every 15 minutes).
- **Cancel**: `POST /pricing/price-changes/{id}/cancel`, an approved change that hasn't taken effect.

| Refusal | Why |
| --- | --- |
| `409 NOT_A_DRAFT` | approving a change already approved (with `current`) |
| `409 NOT_APPROVED` | cancelling a draft, an applied or a cancelled change (with `current`) |
| `409 CONFLICTING_CHANGE` | another approved change of the same date already changes one of the products |
| `422 effectiveDate: DATE_IN_PAST` | the date is before the company's today |
| `422 lines[i].productId: NOT_FOUND` | the product was deleted since the draft was made |

**Filling a draft** (permission `pricing.priceChange.update`; each answers with the change as `GET` shows it, and takes an optional `"version"`):

```json
POST /pricing/price-changes/{id}/add-category
{ "productCategoryId": 4 }

POST /pricing/price-changes/{id}/adjust-prices
{ "percent": "5", "ending": "0.99", "rounding": "UP", "productCategoryId": 4 }
```

- `add-category` adds a line for each enabled product of the category that isn't on the change yet, by product number. Each new line starts at its current price (any line sent without `newPrice` does), so it shows `NO_CHANGE` until adjusted.
- `adjust-prices` sets each line's `newPrice`, on every line or only the category's. With `percent` (-99.99 to 1000): the **current** price raised by it, so running it twice doesn't compound. Then `ending` (0 to 0.99: 0.99 gives 12.99, 0 whole dollars) brings it to that ending, `rounding` `UP` (default), `NEAREST` or `DOWN`. Without `percent`, the line's new price as it is gets the ending. 5% then .99 up: 10.00 gives 10.99, 7.50 gives 7.99.
- Refusals: `409 NOT_A_DRAFT` and `409 VERSION_CONFLICT` (with `current`); `422 productCategoryId: NO_PRODUCTS` (nothing to add), `422 percent: REQUIRED` (neither a percentage nor an ending), `422 lines` or `productCategoryId: NO_LINES` (no line to adjust).

**Shelf labels**: `GET /pricing/price-changes/{id}/pdf` (`pricing.priceChange.read`; `?language=en`, `?download=true`, and `POST /pricing/price-changes/pdf/bulk` like every print) is a sheet of labels to cut, three across, one per line: the product's name, the new price in the product's sales unit (converted from the price unit to the cent) and, when the price unit differs, both with their unit and the price unit's price below ("4,53 $ / UN", then "0,85 $ / FBM"), the product number as a Code 128 barcode and in text, and the date it takes effect. Only an approved or applied change prints (`409 NOT_APPROVED_YET`): its `_meta.can.print` is false before that, and after a cancel.

A sales invoice line takes the product's price **on the invoice date**: a backdated invoice gets the price of that day.

## 13e. Discounts, reason codes and limits

**Reason codes** (`/pricing/reason-codes`, entity routes, permissions `pricing.reasonCode.*`): `code` (upper case, create-only), `name`, `kind` (`DISCOUNT`, `PRICE_OVERRIDE`, `RETURN`, `PAID_IN`, `PAID_OUT`, `NO_SALE`, `VOID`, `PRICE_ADJUSTMENT`, `PAST_PRICE`, `ORDER_CANCEL`), `glAccountId`, `isEnabled`. `glAccountId` is what the till's paid ins and paid outs with this reason post to (§13k): only on the kinds `PAID_IN` and `PAID_OUT` (`422 glAccountId: REASON_TAKES_NO_ACCOUNT`, `params.kind`), an account that takes postings (`HEADING_ACCOUNT`, `ACCOUNT_DISABLED`). It may be left empty, but the till refuses the reason until it is set; the `pos` profile's `ADD_CHANGE`, `DELIVERY` and `SUPPLIES` come without one.

**Limits per role** (`/pricing/discount-limits`, permissions `pricing.discountLimit.*`, one row per role, for every company):

```json
POST /pricing/discount-limits
{ "roleId": 11, "maxLineDiscountPercent": "10", "maxDocumentDiscountPercent": "5",
  "mayOverridePrice": true, "maxPriceOverridePercent": "5", "maySellBelowCost": false }
```

A user's limit is the highest of their roles in the company. A role without a row gives no discount at all; a role with every permission (`ADMINISTRATOR`) gives every limit.

**On a sales invoice** (§13):

```json
POST /sales/invoices
{ "customerId": 7, "discountAmount": "10", "discountReasonCode": "LOYAL",
  "lines": [ { "productId": 12, "quantity": "3", "discountPercent": "10", "discountReasonCode": "LOYAL" },
             { "productId": 15, "quantity": "1", "unitPrice": "97", "priceOverrideReasonCode": "MATCH" } ] }
```

- A line: `discountPercent` **or** `discountAmount` (for the line, not per unit), with `discountReasonCode`. A `unitPrice` other than the line's `listPrice` (read-only: the product's price that day) needs `priceOverrideReasonCode`. In `/meta` these fields (and the invoice's `discountReasonCode`) carry a `lookup` (§11) on `reasonCode` by `code`, among the enabled reasons of their kind (`DISCOUNT` or `PRICE_OVERRIDE`). The invoice: `discountPercent` or `discountAmount` with `discountReasonCode`, spread over the lines (`orderDiscountAmount` on each).
- `lineAmount` is after both discounts; `lineDiscountTotal` and `orderDiscountTotal` on the header say what came off; `subtotal` and the taxes are on what is left.
- Refusals: `DISCOUNT_PERCENT_AND_AMOUNT`, `NOTHING_TO_DISCOUNT`, `DISCOUNT_EXCEEDS_AMOUNT`, `REQUIRED` on a missing reason, `UNKNOWN_REASON_CODE` (not an enabled code of that kind).
- Credit notes take discounts too, without limits and without a list price.

**Above your limit**: the save is refused with `422 OVER_LIMIT` on the field that asks too much (`lines[0].discountPercent`, `lines[0].unitPrice` for a price below the list or below cost, `discountPercent` for the invoice), with `params` `what` (`LINE_DISCOUNT`, `PRICE_OVERRIDE`, `BELOW_COST`, `DOCUMENT_DISCOUNT`), `value` and `limit` in percent (no figures for `BELOW_COST`).

- There is **no approval** in the back office: someone whose role allows it saves the invoice (or a role's limits are raised). A body with `approval` is `422 approval: UNKNOWN_FIELD`. Approvals by PIN are at the till only (§13o).
- What was saved stays on later saves by anyone as long as it doesn't grow: the same product at a unit price no lower and a discount no larger in percent (more units at the same percentage are fine); the invoice's discount no larger in percent. More is checked again against the saver's limits.
- `POST .../calculate` with the same body reports `OVER_LIMIT` in its `errors`, so the client can say so before saving.

## 13f. Employees, POS roles, sales staff and commissions

Every sales invoice and credit note records two people (docs/ARCHITECTURE.md §33.11): `staffId`, the user who posted it (read-only, set by posting), and `salesStaffId`, the **employee** the sale is allocated to, for sales figures and commissions.

**Employees** (`/staff/employees`, a document, permissions `staff.employee.*`, menu group `staff`):

```json
POST /staff/employees
{ "employeeNo": "E-100", "name": "Alice", "userId": 3, "homeSiteId": 1, "commissionPlanId": 2,
  "stores": [ { "siteId": 4 } ] }
```

- `employeeNo`: the staff ID, upper case, create-only, once per company. `userId`: optional, the same person's user account, one employee per user in a company. `homeSiteId`: required, a store. `stores`: the other stores they may work at. `commissionPlanId`: optional; without one, their sales count and earn nothing.
- Refusals: `homeSiteId` or `stores[i].siteId: NOT_A_STORE` (a warehouse), `stores[i].siteId: DUPLICATE_STORE`, `HOME_STORE_LISTED`; `employeeNo` or `userId: ALREADY_EXISTS`.

**POS roles** (`/staff/pos-roles`, permissions `staff.posRole.read` / `staff.posRole.manage`) say what an employee may do in the POS. They work like user roles (§12), with POS permissions only:

| Method | Path | Body | Permission | Answer |
| --- | --- | --- | --- | --- |
| `QUERY` / `GET` | `/staff/pos-roles`, `/staff/pos-roles/{id}`, `.../history` | generic | `staff.posRole.read` | as any resource |
| `GET` | `/staff/pos-roles/{id}/permissions` | – | `staff.posRole.read` | `200 { posRoleId, code, version, allPermissions, permissions: [{ name, description, declared, group }] }` |
| `GET` | `/staff/pos-permissions` | – | `staff.posRole.read` | `200 { data: [{ name, description, declared, group }] }`: what a POS role can name |
| `POST` | `/staff/pos-roles` | `code`, `name`, `allPermissions`?, `isEnabled`?, `permissions`?, the limits? | `staff.posRole.manage` | `201` the role |
| `PATCH` | `/staff/pos-roles/{id}` | `version`, and any of `name`, `allPermissions`, `isEnabled`, `permissions` (the whole new list), the limits | `staff.posRole.manage` | `200` the role |

- **`code`**: upper case, create-only, once per company.
- **`allPermissions`**: every POS permission, including ones added later, and every limit.
- **The limits** (since 4f, §13o), what an employee may take off a price at the till without an approval: `maxLineDiscountPercent`, `maxDocumentDiscountPercent`, `maxPriceOverridePercent` (below the list price) from 0 to 100 with at most 2 decimals (`TOO_SMALL`, `TOO_LARGE`, `TOO_MANY_DECIMALS`), `mayOverridePrice` and `maySellBelowCost` (booleans). All default to 0 and false: no discount. In the `limits` section of the layout.
- **Refusals:** a back-office permission in `permissions` is `422 NOT_A_POS_PERMISSION`, an unknown one `UNKNOWN_PERMISSION`; `ALREADY_EXISTS`, `VERSION_CONFLICT`.
- **Disabled, never deleted:** a disabled POS role gives nothing.
- **Seeded by the `pos` setup profile** (§12b): `CASHIER`, `SENIOR_CASHIER` and `SUPERVISOR`. `/staff/pos-permissions` lists the `pos.*` permissions the POS declares.
- **User roles and overrides refuse `pos.*`** (`422 NOT_A_BACK_OFFICE_PERMISSION`, §12).

**An employee's POS role and PIN:**

- `posRoleId`: optional; without one, no POS. A disabled role can't be newly chosen (`422 posRoleId: DISABLED`).
- `pinSetAt`: read only; `null` means no PIN. The PIN and its hash are never shown.
- **`setPin`**, a record action (`staff.employee.pin`): `POST /staff/employees/{id}/pin { "pin": "482913" }`. The PIN is 4 to 8 digits, as a string, else `422 pin: INVALID_PIN`. It replaces any earlier PIN, and the answer is the employee, sent with `Cache-Control: no-store`.
- **`clearPin`** (`staff.employee.pin`, needs confirmation, offered only when the employee has a PIN): `POST /staff/employees/{id}/clear-pin`. The answer is the employee, or `409 NO_PIN`.
- **History:** both actions move the `version` and show in the history as `PIN_SET` / `PIN_CLEARED`, with the `pinSetAt` change only.
- **Who sets it:** a manager. An employee changing their own PIN comes with the POS screens.

**Commission plans** (`/staff/commission-plans`, a document like the sales setup, permissions `staff.commissionPlan.*`):

```json
POST /staff/commission-plans
{ "code": "STD", "name": "Standard", "defaultRatePercent": "2",
  "rates": [ { "productCategoryId": 3, "ratePercent": "5" }, { "productId": 12, "ratePercent": "8" } ] }
```

A line earns its product's rate, else its category's, else the default. `basis` is `NET_SALES` (the line's amount after discounts, excluding tax) and `earnedOn` `INVOICED` (when the document posts); no other values yet. Refusals: `rates[i].productCategoryId: RATE_TARGET_REQUIRED` (a category or a product, one of them), `DUPLICATE_RATE`.

**On an invoice** (§13): header `salesStaffId`, and on each line `salesStaffId` (null: the invoice's).

- A new invoice saved without `salesStaffId` goes to the creator's own enabled employee, if they have one (`GET /sales/invoices/new` shows it).
- Naming a disabled employee: `422 SALES_STAFF_DISABLED` on that field. One already saved may stay on the draft.
- **Posting** needs an enabled member on every line, its own or the invoice's: `422 lines[i].salesStaffId: SALES_STAFF_REQUIRED` or `SALES_STAFF_DISABLED`. Posting writes the member on each line and one commission entry per line, in the base currency. A credit note's entries are negative.

**Moving a posted document** to another member (`sales.salesStaff.reassign`; the record action `reassignSalesStaff` in `_meta.actions`):

```json
POST /sales/posted-invoices/{id}/reassign-sales-staff
{ "salesStaffId": 4, "lineNo": 2, "version": 3 }
```

Without `lineNo`, every line and the header move. Answers with the invoice. The amounts never change: what the lines earned others is reversed and the new member earns it at their own rate. Refusals: `404` (a draft is not there: edit it), `409 VERSION_CONFLICT`, `422 salesStaffId: REQUIRED`, `INVALID_REFERENCE`, `SALES_STAFF_DISABLED`, `422 lineNo: UNKNOWN_LINE`.

**Commission entries** (`/sales/commission-entries`, read only, `sales.commission.read`): `salesStaffId`, `invoiceId`, `lineId`, `entryDate`, `kind` (`POSTING`, `REASSIGNMENT`), `commissionPlanId`, `basisAmount`, `ratePercent`, `commissionAmount`.

**Reports** (§11, `GET` with the parameters, `/export` for CSV or Excel):

| Report | Path | Parameters | Permission |
| --- | --- | --- | --- |
| `salesCommissions` | `/sales/reports/commissions` | `from`, `to`, `salesStaffId` (optional) | `sales.commission.read` |
| `salesByStaff` | `/sales/reports/sales-by-staff` | `from`, `to` | `sales.invoice.read` |

`salesCommissions` gives, per member, the net sales and the commission over the period, with totals. `salesByStaff` gives, per user who posted, the invoices, credit notes and net sales. Both are in the base currency.

---

## 13g. Taxes: jurisdictions, categories, rates, groups and rules

Each company's own tax data (docs/ARCHITECTURE.md §19.6), which a company starts with from the `ca-tax` setup profile (§12b). Entity routes (§5); groups are a document with their lines, like commission plans. Codes are upper case letters, digits, `_` and `-`, and can't change once created.

| Resource | Path | Permissions | Delete |
| --- | --- | --- | --- |
| Jurisdictions | `/tax/jurisdictions` | `tax.jurisdiction.read`, `.create`, `.update` | none: set `isEnabled` false |
| Categories | `/tax/categories` | `tax.category.read`, `.create`, `.update` | none: set `isEnabled` false |
| Rates | `/tax/rates` | `tax.rate.*` | `409 RECORD_LOCKED` while a group holds it |
| Groups | `/tax/groups` | `tax.group.*` | `409 RECORD_LOCKED` while a rule names it |
| Rules | `/tax/rules` | `tax.rule.*` | yes |

- **Jurisdictions**: `code` (`CA`, `CA-QC`), `name`, `parentId` (optional; not itself nor one under it: `PARENT_CYCLE`), `isEnabled`.
- **Categories**: `code` (`STANDARD`, `ZERO_RATED`, `EXEMPT`), `description`, `isEnabled`. Products and invoice lines name a category by its code.
- **Rates**: `code`, `description`, `jurisdictionId`, `taxKind` (`GST`, `HST`, `QST`, `PST`), `rate` (percent, 0 to 100), `isCompound` (default false), `recoverablePercent` (0 to 100), `calculationOrder` (default 0), `validFromDate`, `validToDate` (optional; not before the start: `BEFORE_START`), `isEnabled`. Only `description`, `validToDate` and `isEnabled` can change after creation: a rate change is a new rate.
- **Groups**: `code`, `description`, `isEnabled`, and `lines`: `[{taxRateId, sortOrder, isEnabled}]`, each rate once (`DUPLICATE_RATE`). A group holds every version of its rates; the document date picks the one in force.
- **Rules**: `jurisdictionId` and `taxCategoryId` (both create-only), `taxGroupId` (`null`: no tax, for zero-rated and exempt supplies), `validFromDate`, `validToDate`, `isEnabled`. Two rules of one jurisdiction and category may not share a day (`OVERLAPPING_RULE` on `validFromDate`), disabled ones included.

A rate change, e.g. Quebec raising the QST to 10 % on 2030-01-01:

```http
POST /tax/rates
{ "code": "QST_10", "jurisdictionId": 12, "taxKind": "QST", "rate": "10", "recoverablePercent": "100",
  "calculationOrder": 1, "validFromDate": "2030-01-01" }

PATCH /tax/rates/2          (QST_9_975)
{ "version": 0, "validToDate": "2029-12-31" }

PATCH /tax/groups/2         (QC_GST_QST: the stored lines by id, the new one without)
{ "version": 0, "lines": [{ "id": 2 }, { "id": 3 }, { "taxRateId": 40, "sortOrder": 2 }] }
```

Documents dated 2030 or later then get 10 %; issued ones keep the rate they were taxed at.

### Tax exemptions (docs/ARCHITECTURE.md §19.7)

| Resource | Path | Permissions | Delete |
| --- | --- | --- | --- |
| Exemption types | `/tax/exemption-types` | `tax.exemptionType.read`, `.create`, `.update` | none: set `isEnabled` false |

- **Types**: `code` (create-only; `FIRST_NATIONS`, `EXPORT` from `ca-tax`), `name`, `exemptGst`, `exemptHst`, `exemptQst`, `exemptPst` (the kinds of tax it takes off, in any province), `numberRequired`, `isEnabled`.
- **On a customer** (`/masterdata/customers`): `taxExemptionCode` (a picker of enabled types), `taxExemptionNumber`, `taxExemptionExpires` (the last day; null: no end). `422 taxExemptionNumber: REQUIRED` when the type requires one; `taxExemptionCode: REQUIRED` for a number or expiry alone; `UNKNOWN_TAX_EXEMPTION`.
- **On an invoice or credit note** (`/sales/invoices`, read-only on `/sales/posted-invoices`): `taxExemptionCode`, `taxExemptionNumber`, `taxExemptionHolder` (whose certificate, when not the customer's). A new draft takes the customer's exemption while it holds on the invoice date; changing the customer takes the new one's unless the exemption was changed by hand; a credit note of an invoice always has the invoice's. The type's taxes are 0 on the draft. Posting refuses `taxExemptionNumber: REQUIRED`, `TAX_EXEMPTION_DISABLED`, `TAX_EXEMPTION_EXPIRED` (the customer's own card expired by the invoice date), `CREDIT_EXEMPTION_MISMATCH`. The PDF prints the type, number and holder under the totals.
- **Report** `salesTaxExemptions`: `GET /sales/reports/tax-exemptions?from=2026-12-01&to=2026-12-31&code=FIRST_NATIONS` (`code` optional; `sales.invoice.read`): `{from, to, currency, rows: [{id, invoiceNo, kind, invoiceDate, customerNo, customerName, holder, exemptionCode, exemptionNumber, baseSubtotal}], totals: {baseSubtotal}}`, credit notes below zero, in the base currency.

## 13h. Workstations: the company's computers

Each computer of a company, the store it stands in, its peripherals set up centrally, and the pairing that tells the server which computer a request comes from (docs/ARCHITECTURE.md §36). Entity routes (§5) at `/devices/workstations`, permissions `devices.workstation.*`; pairing needs `devices.workstation.pair`. Not in the SYSTEM company (`403 SYSTEM_COMPANY`).

- **Fields**: `code` (20, unique in the company), `description`, `isEnabled`; peripherals, each optional: the receipt printer, either on the network, `receiptPrinterAddress` (`host` or `host:port`, no scheme; ESC/POS over TCP, port 9100 if none), or on the computer itself (USB), `receiptPrinterQueue` (the name of a print queue there, sent its jobs raw; 127 characters, letters, digits and `_ . @ + -`; never with an address: `NOT_APPLICABLE`); `receiptPrinterWidth` (`MM_58`: 32 columns, `MM_80`: 48 columns, 576 dots, `MM_80_512`: 42 columns, 512 dots, Epson's TM-T88 line); `cashDrawer` (`NONE` by default, or `RECEIPT_PRINTER`, which needs a receipt printer: `receiptPrinterAddress` `REQUIRED` without one), `customerDisplay` (default false), `paymentTerminalAddress`, `paymentTerminalId`, `labelPrinterAddress`. A port outside 1 to 65535 is `INVALID_PORT`.
- **Test page**: `POST /devices/workstations/current/test-print` (no body; the `X-Device-Key`, no permission: it is the caller's own computer; `404 DEVICE_NOT_PAIRED` as `current`) answers `{printer, columns, plain, escpos}`: the receipt printer's test page in the caller's language, nothing recorded. It names the workstation and its printer, prints a ruler exactly `columns` wide (a wrong `receiptPrinterWidth` makes it wrap), the accents, bold and large text and a barcode, and opens the cash drawer when one is wired. `printer`, `escpos` and `plain` are as on a receipt (§13n).
- **Read only, filled by the server**: `paired`, `pairedAt`, `pairedHost`, `pairedPlatform` (`mac` / `win`), `clientVersion`, `lastSeenAt`. Sending one is `422 READ_ONLY`.
- **Nothing secret** is ever in these fields: payment credentials stay on the server.

### Pairing, run on the computer being paired

```http
POST /devices/workstations/{id}/pair
{ "version": 0, "installId": "5f0c...uuid", "host": "FRONT-PC", "platform": "win", "clientVersion": "1.2.3" }
```

```json
{ "deviceKey": "Qm9...43 characters", "workstation": { "id": 7, "code": "POS-01", "paired": true, "...": "..." } }
```

- `deviceKey` is shown only here (`Cache-Control: no-store`); the server keeps its SHA-256. Keep it encrypted on the computer (the OS keychain), one per server and company, and never log it.
- `version` is the row's, as for a `PATCH`: a stale one is `409 VERSION_CONFLICT` with `current`.
- Pairing a paired row replaces its key: the computer that held it is no longer recognized. Pairing another row from the same `installId` unpairs the first: one row per install and company.
- `installId`: 1 to 64 letters, digits or dashes; `platform`: `mac` or `win`; `host` up to 255, `clientVersion` up to 50 characters. All four are required.
- In `_meta.actions` as `pair` (with its `confirm` text) on every row the caller may pair, with no `params`: the client fills the body itself.

`POST /devices/workstations/{id}/unpair` (no body, from any computer): drops the key; answers the row. Pairing and unpairing end the POS sessions opened on the row (§13i). `409 NOT_PAIRED` when it has none. In `_meta.actions` as `unpair` on paired rows only. Both are audited (`PAIRED`, `UNPAIRED` in the row's history).

### Identifying the computer

Once paired, send `X-Device-Key: <deviceKey>` on that company's requests.

`GET /devices/workstations/current`: the row this key is paired to, with `_refs` and `_meta`, enabled or not (check `isEnabled`). No permission needed beyond being in the company: it is the caller's own computer. `404 DEVICE_NOT_PAIRED` for no key, an unknown key, or one unpaired, replaced or deleted since: drop the stored key. A key paired in another company finds nothing in this one.

Elsewhere a missing or wrong key is ignored, except for the POS: its sign-in, and every request made with a POS session, answer `403 DEVICE_NOT_PAIRED` (§13i). The key is the computer's, not a user's: it never signs anyone in by itself.

### A workstation's store and store accounts

- **`siteId`** on a workstation: optional, the store it stands in (a `STORE` site of the company, else `422 siteId: NOT_A_STORE`). The POS opens only on a workstation of the store account's store (§13i).
- **Store accounts** (`/devices/store-accounts`, entity routes as in §5, permissions `devices.storeAccount.*`, resource `storeAccount`): the user accounts that belong to one store. Such an account signs in with its password on that store's computers, and employees open POS sessions under it (coming next).
  - **Fields:** `userId` (required), `siteId` (required, a store) and `isEnabled`.
  - **One per user in a company:** `422 userId: ALREADY_EXISTS`; deleting one frees the user.
  - **The user must be able to work in the company:** while the store account is enabled, its user must be enabled, with enabled access to the company (`422 userId: NOT_AN_ACTIVE_MEMBER`). Give the account access (§12) first.
  - A head office account simply has no store account.
  - Its `/meta` title is `userId`, its subtitle `siteId`: show them by their `_refs` titles. The sign-in answers say where a user is one (§4, `storeAccount`).

## 13i. POS sign-in

In a store, the store account (§13h) signs the computer in with its password; launching the POS then asks for an employee's staff ID and PIN (§13f), which open a **POS session**: that employee, on that workstation, under the account's session (docs/ARCHITECTURE.md §37.6). "Switch cashier" signs out and asks again.

### `POST /pos/sign-in`

Called with the **store account's** token, the computer's `X-Device-Key`, and the company (`X-Company-Id` or the default):

```http
POST /pos/sign-in
X-Device-Key: Qm9...
{ "employeeNo": "C-1", "pin": "1234" }
```

```json
{
  "token": "Zx8...43 characters",
  "expiresAt": "2026-12-19T15:00:00Z",
  "idleTimeoutSeconds": 1800,
  "employee": { "id": 4, "employeeNo": "C-1", "name": "Chloe", "posRole": { "id": 2, "code": "CASHIER", "name": "Cashier" },
                "limits": { "unlimited": false, "maxLineDiscountPercent": "10.00", "maxDocumentDiscountPercent": "5.00",
                            "mayOverridePrice": true, "maxPriceOverridePercent": "10.00", "maySellBelowCost": false } },
  "workstation": { "id": 7, "code": "POS-01" },
  "store": { "id": 3, "code": "MTL", "name": "Montreal" },
  "companyId": 2
}
```

- The token is shown only here (`Cache-Control: no-store`). Keep the account's token too: the POS session runs under it, and so ends with it (`expiresAt`).
- `employeeNo` is matched case aside. Each sign-in on the same account session replaces the POS session before it.
- Audited as `POS_SIGNED_IN` on the employee, with the workstation.
- `employee.limits` (since 4f) are the POS role's (§13f, §13o): ask for an approval before sending what is above them. `unlimited` for a role with `allPermissions`.

Refused, in this order:

| Refused | With |
| --- | --- |
| Called with a POS session's token | `403 POS_SESSION` |
| The account may not work in the company | `403 COMPANY_ACCESS_DENIED` |
| `employeeNo` or `pin` missing, another field | `422 REQUIRED`, `UNKNOWN_FIELD` |
| The account is no enabled store account in the company | `403 NOT_A_STORE_ACCOUNT` |
| No `X-Device-Key`, or not an enabled workstation of the company | `403 DEVICE_NOT_PAIRED` |
| The workstation has no store, or another store than the account's | `403 STORE_MISMATCH` |
| 20 failures on this workstation, or 5 for this staff ID on any workstation, in 15 minutes | `429 LOGIN_RATE_LIMITED` |
| An unknown or disabled employee, no PIN or a wrong one, not allowed at this store, or no POS role giving `pos.sale.make` | `401 INVALID_CREDENTIALS` (nothing says which) |

### The store account's session on a till

Since 2026-12-23, the first successful sign-in with an account session binds that session to the workstation, so the store password isn't asked for every morning:

- It lasts 90 days from that sign-in (`auth.tillSession.maxLifetime`), used or not: no idle timeout. Later sign-ins don't push the end back. Read `expiresAt` in the sign-in's answer or in `GET /auth/session`. Before the first sign-in it is an ordinary session (8 hours idle, 7 days at most).
- Its token then works **only with that workstation's `X-Device-Key`**, on every route: `403 DEVICE_NOT_PAIRED` without it or with another's (the session stays: send the right key). Only `GET /auth/session` and `POST /auth/logout` do without, so a client can restore a kept token before it knows the company.
- Its company is the till's: another `X-Company-Id` is `403 COMPANY_ACCESS_DENIED`.
- It ends (`401 SESSION_INVALID`, show the sign-in form) when the workstation is paired again, unpaired, disabled, or moved to another store; when the store account is disabled or moved, or the user loses access to the company; and like any session, at logout, when the user is disabled or their password is set. An ended session stays ended.

### Requests with a POS token

Send the POS token as `Authorization: Bearer`, **with the same `X-Device-Key`**, on every request:

- It holds the account's back-office permissions (product and customer lookups...) plus the employee's POS ones (`pos.sale.make`...): see `GET /auth/me` or `/meta`. An account token never holds a `pos.*` permission.
- Its company is the session's; another `X-Company-Id` is `403 COMPANY_ACCESS_DENIED`.
- Without the key, or with another computer's: `403 DEVICE_NOT_PAIRED`. The session stays: send the right key.
- It ends (`401 SESSION_INVALID`, sign the employee in again) after 30 minutes without use, when the account session ends, at sign-out, and as soon as the employee may no longer sign in there: disabled, POS role gone, disabled or no longer giving `pos.sale.make`, no longer at that store; or the workstation disabled or moved, the store account disabled, the account's access to the company disabled. An ended session stays ended: undoing the cause doesn't bring it back. Using it keeps the account session alive.
- Pairing the workstation again, or unpairing it (§13h), ends the POS sessions opened on it and the store account's session there: no token ever follows a workstation to another computer.

### `GET /pos/session`

With a POS token (and its `X-Device-Key`): who is signed in and where, for a till restoring a kept POS token after a restart. The sign-in's answer without the token, as it stands now:

```json
{
  "expiresAt": "2026-12-19T15:00:00Z",
  "idleTimeoutSeconds": 1800,
  "employee": { "id": 4, "employeeNo": "C-1", "name": "Chloe", "posRole": { "id": 2, "code": "CASHIER", "name": "Cashier" },
                "limits": { "unlimited": false, "maxLineDiscountPercent": "10.00", "maxDocumentDiscountPercent": "5.00",
                            "mayOverridePrice": true, "maxPriceOverridePercent": "10.00", "maySellBelowCost": false } },
  "workstation": { "id": 7, "code": "POS-01" },
  "store": { "id": 3, "code": "MTL", "name": "Montreal" },
  "companyId": 2
}
```

With an account token: `404 NO_POS_SESSION`. A POS token that has ended: `401 SESSION_INVALID`, as on any route.

### `POST /pos/sign-out`

`204`, no company needed. With the POS token: ends that POS session. With the account's token: ends the account's POS session, and the account stays signed in. `/auth/logout` with the account's token ends both.

---

## 13j. POS setup: tender types, stores and registers

The back office side of the POS (docs/ARCHITECTURE.md §33.2, §33.5, §33.15 step 4a). Entity routes (§5), each with its resource in `/meta`. Permissions are `posAdmin.*`, not `pos.*`: `pos.*` ones belong to POS roles only (§13f) and a user role can't hold them. The `pos` profile (§12b) gives the accounts, the setup and six tender types (on account, `ACCOUNT`, since 2026-12-22); stores and registers are set up by hand.

| Path | Resource | Permissions |
| --- | --- | --- |
| `/pos/setup` | `posSetup` | `posAdmin.setup.*` |
| `/pos/tender-types` | `tenderType` | `posAdmin.tenderType.*` |
| `/pos/stores` | `posStore` | `posAdmin.store.*` |
| `/pos/registers` | `posRegister` | `posAdmin.register.*` |

- **POS setup** (one per company; a second `POST` is `409 POS_SETUP_EXISTS`, change the one there): `safeAccountId`, `overShortAccountId`, `roundingAccountId`, `depositsAccountId`, each optional. An account named takes postings: `422 HEADING_ACCOUNT`, `ACCOUNT_DISABLED`.
- **Tender types**: `code` (20, unique, capitals, digits, `_` and `-`), `name`, `kind` (`CASH`, `CHEQUE`, `CARD`, `GIFT_CARD`, `STORE_CREDIT`, `ON_ACCOUNT`; fixed once created), `glAccountId`, `isCounted`, `opensDrawer`, `givesChange`, `mayRefund`, `sortOrder` (the payment buttons' order, default 0), `isEnabled`.
  - Flags left out on create follow the kind: cash is counted, opens the drawer and gives change; a cheque is counted and opens the drawer; a card is counted; gift cards, store credit and on account are none of these. Every kind may refund.
  - `422 givesChange: CHANGE_ONLY_CASH`. Cash posts to the register's till: `422 glAccountId: CASH_HAS_NO_ACCOUNT` when one is named. On account posts nothing (the invoice stays open, §13s): `422 glAccountId: NO_ACCOUNT_FOR_KIND` when one is named. Every other kind needs its account: `422 glAccountId: ACCOUNT_REQUIRED`, and the account checks above.
  - One tender type per card brand (DEBIT, VISA, MC), so the closing report matches the processor's statement.
- **Stores**: `code`, `name`, `siteId`, `walkInCustomerId` (required: who a sale without a customer is invoiced to), `defaultSalesStaffId`, `returnDays` (default 30), `priceAdjustmentDays` (default 14), `noReceiptPriceDays` (default 90, 0 to 3650: the window a return without a receipt is priced over, §13q), `chequeLimit` (the most one cheque may pay, 2 decimals, null for no limit, §13m), `minimumDepositPercent`, `receiptHeaderFr`, `receiptHeaderEn`, `receiptFooterFr`, `receiptFooterEn` (500 each, multi-line), `glDimensionValueId`, `isEnabled`.
  - `siteId` is fixed once created, one store per site (`422 siteId: ALREADY_EXISTS`). It must be a store (`NOT_A_STORE`) with a default location, where the registers' stock leaves from (`SITE_WITHOUT_DEFAULT_LOCATION`, with `params.code`): set the site's `defaultLocationId` first (§5).
  - `422 walkInCustomerId: CUSTOMER_DISABLED`, `defaultSalesStaffId: SALES_STAFF_DISABLED`.
  - A store's walk-in customer can't be deleted (`409`, `_meta.can.delete` false); disable it or change the store.
- **Registers**: `code` (capitals, digits, `_`, `-`), `name`, `storeId` (fixed once created), `workstationId`, `hasCashDrawer` (default true), `cashAccountId` (the till), `isEnabled`.
  - `workstationId` is optional (a register without one is set up but sells nowhere), one register per workstation (`ALREADY_EXISTS`), and the workstation stands in the store's site (`422 workstationId: WORKSTATION_OF_ANOTHER_STORE`, `params.code`; §13h).
  - With a cash drawer, `cashAccountId` is required (`422 cashAccountId: CASH_ACCOUNT_REQUIRED`) and takes postings. The `pos` profile's till is account 1015; several registers may share it or have one each.

## 13k. POS drawer sessions

The drawer at the till (docs/ARCHITECTURE.md §33.3, §33.15 step 4b). Every `/pos/drawer` route takes a POS session's token (§13i) and the workstation's `X-Device-Key`; it works on the register standing on that workstation (`409 NOT_A_REGISTER`, `params.code`, when none), with the signed-in employee. `403 POS_SESSION_REQUIRED` with a user's token, `403 DEVICE_NOT_PAIRED` without a paired workstation. The permission is checked before the body is read; paid outs and no sales take `pos.sale.make` there, then their own permission or an approval in the body (§13o). Amounts are numbers or strings with at most 2 decimals, answered as `"150.00"`.

| Route | Permission | Body | Answer |
| --- | --- | --- | --- |
| `GET /pos/drawer` | `pos.sale.make` | | the drawer |
| `POST /pos/drawer/open` | `pos.session.open` | `{openingFloat}` | `200` the drawer and its print |
| `POST /pos/drawer/drops` | `pos.cash.drop` | `{amount, note}` | `201` the movement and its print |
| `POST /pos/drawer/paid-ins` | `pos.cash.paidIn` | `{amount, reasonCode, note}` | `201` the movement and its print |
| `POST /pos/drawer/paid-outs` | `pos.cash.paidOut`, or an approval (§13o) | `{amount, reasonCode, note, approval}` | `201` the movement and its print |
| `POST /pos/drawer/no-sales` | `pos.cash.noSale`, or an approval (§13o) | `{reasonCode, note, approval}` | `201` the movement and its print |
| `GET /pos/drawer/movements` | `pos.sale.make` | | `{data: [...]}`, the open session's movements, oldest first (`409 NO_OPEN_SESSION`); no totals, so the count stays blind |
| `GET /pos/drawer/x-report` | `pos.report.read` | | the X report and its print |
| `POST /pos/drawer/close/kick` | `pos.session.close` | | `200` the print that opens the drawer for the closing count |
| `POST /pos/drawer/close` | `pos.session.close` | `{counts, closingFloat}` | `200` the Z report and its print |
| `GET /pos/drawer/last-report` | `pos.report.read` | | the last Z report and its print (`404 NO_CLOSED_SESSION`) |
| `GET /pos/sessions/{id}/report` | `posAdmin.session.read` | | any session's X or Z report (back office) |

- **The drawer**: `{register: {id, code, name}, hasCashDrawer, store: {id, code, name}, session, lastClosingFloat, warnings}`. `session` is the open one, `{id, sessionNo, businessDate, openedAt, openedBy: {id, employeeNo, name}, openingFloat}`, or null. `lastClosingFloat` is what the last session left in the drawer, the float to count. `sessionNo` reads `REG-N` (the register's code and its Nth session).
- **A count** (a float, a tender at the close) is `{"amount": "150.00"}` or `{"denominations": [{"value": "20.00", "count": 5}, ...]}`, never both (`422 AMOUNT_OR_DENOMINATIONS`; `DUPLICATE_DENOMINATION`). Denominations are kept and summed.
- **Open**: `openingFloat` optional (none: 0); none at all on a register without a cash drawer (`422 openingFloat: NO_CASH_DRAWER`). `409 SESSION_ALREADY_OPEN`, `REGISTER_DISABLED`, `STORE_DISABLED`, `WORKSTATION_OF_ANOTHER_STORE`. A float other than `lastClosingFloat` posts the difference between the till and the safe. Warning `register: CASH_DRAWER_NOT_WIRED` when the workstation's `cashDrawer` is `NONE` (§13h): the drawer opens by hand.
- **Movements** need an open session (`409 NO_OPEN_SESSION`) on a register with a drawer (`409 NO_CASH_DRAWER`); `amount` above 0 (`MUST_BE_POSITIVE`). A paid in, a paid out and a no sale each name an enabled reason code of their own kind (`PAID_IN`, `PAID_OUT`, `NO_SALE`, §13e; `422 reasonCode: UNKNOWN_REASON_CODE`). A paid in and a paid out post to the reason's `glAccountId`; the till never names an account (`accountId` is `UNKNOWN_FIELD` since 2026-12-23). `422 reasonCode`: `REASON_WITHOUT_ACCOUNT` (`params.code`) until the back office sets one, `HEADING_ACCOUNT`, `ACCOUNT_DISABLED`, `TILL_ACCOUNT` (the register's own till). Each but a no sale posts its journal entry at once. Answer: `{id, sessionId, movementNo ("REG-N/M"), kind, amount, accountId, reasonCode, note, employee, approvedBy, createdAt, journalEntryId}` (`approvedBy` `{id, employeeNo, name}` or null, §13o). With an `Idempotency-Key`, a retry answers the first movement and the same print, `201` with `Idempotent-Replayed: true`.
- **The print** (since 2026-12-23): three fields beside the answer's own, as a receipt's (§13n). `layout` is the slip, to show it on a screen (null when nothing is printed); `printer` the workstation's receipt printer (null without one); `escpos` the job, base64, to send as it is (null when there is nothing to send).
  - The drawer opens (the job's kick) on the opening, the four movements and `close/kick`, when the register has a drawer and the workstation's `cashDrawer` is `RECEIPT_PRINTER`. Otherwise the drawer is opened by hand.
  - A drop, a paid in and a paid out print a slip with a line to sign. The opening, a no sale and `close/kick` only open the drawer: no paper.
  - The X and Z reports print without opening the drawer; a Z report has a line to sign. Reading `x-report` or `last-report` changes nothing, so send `escpos` only when the cashier asks for paper.
  - In the request's language, as wide as the workstation's printer (48 columns without one).
- **Opening the drawer for the count**: `POST /pos/drawer/close/kick`, before `close`, with an open session (`409 NO_OPEN_SESSION`) on a register with a drawer (`409 NO_CASH_DRAWER`). Each one is in the session's history (`DRAWER_KICKED`, with the employee).
- **Close** (a blind count: the client shows no expected amount before it): `counts`, one per enabled tender type with `isCounted`, cash only on a register with a drawer: `[{tenderTypeId, amount | denominations}]` (`422 counts: COUNT_MISSING`, `params.codes`; `counts[i].tenderTypeId: NOT_COUNTED`, `DUPLICATE_TENDER`). `closingFloat`, the cash left in the drawer for the next session: required with a drawer, at most the cash counted (`MORE_THAN_COUNTED`). Posts one entry: each tender's over or short against the over/short account, and the cash counted less the closing float from the till to the safe. A closed session never reopens.
- **Reports**: `{report: "X" | "Z", sessionId, sessionNo, status, register, store, businessDate, openedAt, openedBy, closedAt, closedBy, openingFloat, floatFromSafe, movements, totals: {drops, dropTotal, paidIns, paidInTotal, paidOuts, paidOutTotal, noSales}, tenders: [{tenderTypeId, code, name, kind, expected, counted, overShort}], cashExpected, cashCounted, cashOverShort, closingFloat, cashToSafe, openingJournalEntryId, closingJournalEntryId}`. On an X report `counted`, `overShort` and the cash figures past `cashExpected` are null. The expected cash is the float plus paid ins, less paid outs and drops, plus the cash kept from sales (taken less change); every other tender is expected at its takings (§13m). `sales: {transactions, total, changeGiven, cashRounding, returns: {transactions, total}, postVoids: {transactions, total}, priceAdjustments: {transactions, total}, onAccount: {transactions, total}, accountPayments: {transactions, total}, taxExempt: {transactions, total}}` sums the session's completed carts (`transactions` and `total` leave out the payments on account, §13s); `returns` counts those with return lines (not post-voids) and their return lines' amount with tax, below zero, `postVoids` the post-voids (§13q) and their totals, `priceAdjustments` those with price adjustment lines and those lines' amount with tax (§13r), `onAccount` the carts with something on account and what they charged to it less what returns gave back to it (§13s), `accountPayments` the payments on account and their amounts (§13s), `taxExempt` the carts with a tax exemption and their subtotals (§13t).
- `409 POS_SETUP_INCOMPLETE` (`params.missing`: `cashAccountId`, `safeAccountId`, `overShortAccountId`) when a posting needs an account the register or the POS setup (§13j) lacks.
- **Back office**: `/pos/sessions` (`posSession`) and `/pos/cash-movements` (`posCashMovement`), read-only entity routes (§5) under `posAdmin.session.read`. While a session is open, a register's `workstationId`, `hasCashDrawer` and `cashAccountId` are locked; a register that ever had a session can't be deleted (`409 RECORD_LOCKED`), disable it.

## 13l. POS cart and the register catalog

The cart at the till (docs/ARCHITECTURE.md §33.4, §33.15 step 4c, §33.17). Like the drawer (§13k), every route takes a POS session's token and the workstation's `X-Device-Key`, works on that register and its open session (`409 NO_OPEN_SESSION`), and needs `pos.sale.make`. Paying and completing are §13m.

| Route | Body | Answer |
| --- | --- | --- |
| `POST /pos/carts` | `{customerId, salesStaffId, note, discountPercent, discountAmount, discountReasonCode, lines, accountPayment, approval}`, all optional | `201 {cart, warnings}` |
| `GET /pos/carts/current` | | `{cart, warnings}` (`404 NO_OPEN_CART`) |
| `GET /pos/carts/suspended` | | `{data: [...]}`, the store's suspended carts, oldest first |
| `GET /pos/carts/quotes` | | the company's saved quotes (§13u) |
| `GET /pos/carts/{id}` | | `{cart, warnings}`, any cart of the store |
| `PATCH /pos/carts/{id}` | the document, with `version`; `approval` (§13o) | `{cart, warnings}` |
| `POST /pos/carts/{id}/scans` | `{scans: [{code, quantity}], approval}` (§13o) | `{cart, warnings, rejected}` |
| `POST /pos/carts/{id}/suspend` | `{note, version}`, optional | `{cart, warnings}` |
| `POST /pos/carts/{id}/resume` | `{approval}`, optional (§13o) | `{cart, warnings}` |
| `POST /pos/carts/{id}/void` | `{reasonCode, note, version, approval}` | `{cart, warnings}` |
| `GET /pos/catalog?cursor=` | | a catalog page |

- **The cart** is a document (§13, Drafts): `{id, version, storeId, registerId, sessionId, status, openedByEmployeeId, customerId, salesStaffId, currencyId, placeOfSupply, locationId, note, discountPercent, discountAmount, discountReasonCode, discountApprovedByEmployeeId, lineDiscountTotal, orderDiscountTotal, subtotal, gstAmount, hstAmount, qstAmount, pstAmount, taxTotal, total, accountPayment, taxExemptionCode, taxExemptionNumber, taxExemptionHolder, suspendedAt, suspendedByEmployeeId, lines, _refs}`; a finished one (the answers of `/complete` and `/void`) has `payments` and `lineCount` in place of `lines`, and `voidedAt, voidedByEmployeeId, voidApprovedByEmployeeId, voidReasonCode, voidNote` and the completion fields (§13m), absent while it is live (`accountPayment`: a payment on account's amount, §13s; the tax exemption, §13t). `status` is `OPEN`, `SUSPENDED`, `COMPLETED` (§13m) or `VOIDED`. A line: `{id, lineNo, lineKind ("SALE"), productId, barcode, description, quantity, unitOfMeasureId, unitQuantity, stockQuantity, priceUnitPrice, listPrice, unitPrice, priceOverrideReasonCode, discountPercent, discountAmount, discountReasonCode, orderDiscountAmount, approvedByEmployeeId, taxCategoryCode, lineAmount, taxAmount, salesStaffId}`. One open cart per register (`409 CART_ALREADY_OPEN`, `params.id`). A new cart takes the store's place of supply and location, and the cashier as sales staff; `registerId` and the like in the start body are `READ_ONLY`.
- **Payments are among `lines`**, after the products, `lineKind` `PAYMENT`: `{id, lineNo, lineKind, description (the tender's name), paymentNo, tenderTypeId, paymentAmount, paymentReference, paymentBank, cardLast4, paymentStatus, terminalMessage, takenByEmployeeId, approvedByEmployeeId, voidedAt, voidedByEmployeeId}`, their product fields null (and a product's payment fields null). `id` is the payment's in `checkout.payments` and in the payment routes (§13m). They are written by those routes only: in a `PATCH`, a payment sent back as `{id}` alone, or left out, stays as it is; with any other field it is `422 lines[i].id: UNKNOWN_LINE`, and a new line of that kind `lines[i].lineKind: INVALID_VALUE`. Payments that don't count (voided, declined...) stay listed: read `paymentStatus`.
- **`_refs.customerId`** is always there when the cart has a customer, whatever the store account may read.
- **Every write prices the cart**: prices, taxes and totals are the server's; send `version` and the fields you change. `warnings` never stop a save: `lines[i].quantity: NOT_AVAILABLE` (`params.available`, `productNo`, `siteCode`) when the store's site has less on hand than the line (never below 0: `available` is 0 and the message says none once stock is oversold), `placeOfSupply: PLACE_OF_SUPPLY_REQUIRED`, a tax problem. Refused (`422`): `MUST_BE_POSITIVE`, `READ_ONLY` (list prices, ratios, amounts), a discount or price override refused (§13o), a product newly named that is disabled (`PRODUCT_DISABLED`) or without a price (`NOT_PRICED`), a disabled customer or sales staff. `409 VERSION_CONFLICT` carries `current`, the cart as it is now.
- **Units** (since 6b, ARCHITECTURE §33.17): a line is in a unit of its product. `unitOfMeasureId` is the scan's (the barcode's unit, else the product's sales unit), or the one a `PATCH` names: a new line `{productId, unitOfMeasureId, quantity}`, or `{id, unitOfMeasureId}` to change a sale line's unit (a sellable unit of the product, from the catalog's `units`). `unitQuantity` / `stockQuantity` are its ratio to the stock unit, kept while the line stays in that unit. `priceUnitPrice` is the product's price per its price unit; `listPrice` that price in the line's unit, rounded to the cent once (0.85 / FBM is 4.53 a piece of "16 FBM = 3 UN"). A line changing unit is priced again: its price override goes unless the same `PATCH` sends `unitPrice`. Refused on `lines[i].unitOfMeasureId` for a unit newly chosen: `NOT_A_PRODUCT_UNIT`, `NOT_SELLABLE`, `UNIT_DISABLED` (`code`); a `RETURN` or `PRICE_ADJUSTMENT` with a receipt stays in the unit sold (`UNIT_AS_SOLD`). A quantity newly sent, or of a unit newly chosen, has at most the unit's `decimals` (`lines[i].quantity: TOO_MANY_DECIMALS`, `params: {scale, code}`: 1.5 pieces is refused when the piece is whole). The below-cost check compares the line's net price with the cost of one of its unit. The receipt prints the quantity and unit of a line in another unit than the stock unit even for one ("1 BDL x 942,93").
- **Scans**: up to 100 per call; `code` is a barcode or a product number (at most 50 characters), `quantity` above 0, default 1; a barcode's own quantity multiplies it (a case of 6). A scan is in the barcode's unit, else the sales unit; a scan of a product already on a line in the same unit (and without its own sales staff) adds to that line. Send the scans made while a write is in flight together in the next call. `rejected` lists the scans not added, `{field: "scans[i].code", code, message, params}`: `UNKNOWN_CODE`, `PRODUCT_DISABLED`, `NOT_PRICED`, `NOT_SELLABLE`, `UNIT_DISABLED`, and on `scans[i].quantity` `TOO_MANY_DECIMALS` (more than the unit's decimals, `params: {scale, code}`); the rest are saved. Keep a rejected scan on screen, marked. With an `Idempotency-Key`, a retry adds once and answers the same `rejected` (`Idempotent-Replayed: true`; the same key with another body is `409 IDEMPOTENCY_KEY_REUSED`).
- **A line by search**: `PATCH` with `lines` holding every line kept (`{id}` alone keeps one unchanged) and the new one as `{productId, quantity}` (in the sales unit), or `{productId, unitOfMeasureId, quantity}`. A line left out is removed.
- **Writes need an open cart** of this register: `409 CART_NOT_OPEN` (`params.status`), `CART_OF_ANOTHER_REGISTER`. A cart with approved payments can't be changed, suspended or voided: `409 CART_HAS_PAYMENTS` (`params.count`); void the payments first (§13m).
- Every answer also carries `checkout` (§13m).
- **Suspend**: `409 EMPTY_CART`. The register is then free for another cart. A suspended cart in the list: `{id, register: {id, code, name}, customer, note, total, lines (a count), suspendedAt, suspendedBy, openedBy}`. **Resume** on any register of the store whose open cart is none (`409 CART_ALREADY_OPEN`): the cart moves to that register and its lines are priced again (prices may have changed). `409 CART_NOT_SUSPENDED`.
- **Void**: an empty cart needs no body. One with lines needs `pos.transaction.void` (`403 PERMISSION_DENIED`), or an approval (§13o) and an enabled reason code of type `VOID` (`422 reasonCode: REQUIRED`, `UNKNOWN_REASON_CODE`). The voided cart answers without `lines` (`lineCount` says how many it had; its history has them).
- **The drawer's close** (§13k) is `409 OPEN_CART` (`params.id`) while the open cart has lines; an empty open cart is voided for you. Suspended carts don't stop a close.
- **The catalog**: `{products: [{id, productNo, name, type, productCategoryId, unitOfMeasureId, unitCode, salesUnitId, unitPrice, units, taxCategoryCode, isEnabled, isDeleted, changedAt}], barcodes: [{id, productId, barcode, lookupKey, quantity, unitOfMeasureId, isEnabled, isDeleted, changedAt}], categories: [{id, code, name, isEnabled, isDeleted, changedAt}], cursor, complete}`. `unitPrice` is today's price of one `salesUnitId`, before taxes, as a new line takes it; null for a deleted product, or one priced in another currency than the carts'. It is for display: the cart prices its lines itself. A price change taking effect brings its product in the next page. `categories` are the product categories to browse by (`productCategoryId`), sent once each, then when they change. `unitOfMeasureId` / `unitCode` are the stock unit; `units` the units the product sells in, the stock unit first: `{unitOfMeasureId, code, decimals, unitQuantity, stockQuantity, isEnabled}` ("unitQuantity of it = stockQuantity of the stock unit"); a change of a product's units comes as a change of the product. A barcode's `unitOfMeasureId` is the unit one scan is in (`quantity` of it); null: the product's sales unit. Start without `cursor`, keep the `cursor` of each answer and ask again while `complete` is false; later, ask with the last cursor for what changed. Rows may come again (the last minute is read twice): keep the last copy by `id`. Disabled and deleted rows come so the cache can drop them. The cursor is opaque; one kept from before prices were in the catalog (2026-12-23) reads everything again; a bad one is `422 cursor: INVALID_VALUE`.
- **Back office**: the live carts (open, suspended, quotes) are `/pos/active-carts` (`posCart`) and the finished ones (completed, voided) `/pos/transactions` (`posTransaction`), under the same id: a live cart is `404` on the second, a finished one on the first. `GET /pos/active-carts/{id}` has its `lines`, products and payments (listed by `/pos/active-cart-lines`, `posCartLine`). `GET /pos/transactions/{id}` is a header with its `payments` and no `lines`: `lineCount`, `returnedTotal`, `adjustedTotal` (below zero, null when nothing came back), `linesApproved`, and its links `invoiceId`, `registerEntryId`, `journalEntryId`, `customerOrderId`. Read-only routes (§5) under `posAdmin.transaction.read`. FactBoxes in `/meta`: `customerBalance` and `customerStatistics` on both; `products` (the invoice's lines, `/sales/posted-invoice-lines`), `documents` (every invoice, credit note and entry it made, `/sales/register-links`) and `receiptPrints` on `posTransaction`. A voided transaction has no `registerEntryId`, and neither it nor one without a sale line an `invoiceId`: show those lists empty when the link is null, don't query them. History: `CREATED`, `SUSPENDED`, `RESUMED`, `QUOTED`, `APPROVED`, then `VOIDED` or `COMPLETED`; a transaction's starts at its cart.

## 13m. POS payments and completion

Paying and completing a cart (docs/ARCHITECTURE.md §33.5, §33.13, §33.15 step 4d). Same token, `X-Device-Key`, register, open session and `pos.sale.make` as the cart (§13l), and the same refusals for a cart that isn't open or is another register's.

| Route | Body | Answer |
| --- | --- | --- |
| `POST /pos/carts/{id}/payments` | `{tenderTypeId, amount, reference, bank, cardLast4}` | `200 {cart, checkout, warnings}` |
| `POST /pos/carts/{id}/payments/{paymentId}/void` | | `200 {cart, checkout, warnings}` |
| `POST /pos/carts/{id}/complete` | `{version}`, optional | `200 {cart, checkout, warnings}` |
| `GET /pos/carts/{id}/payments/{paymentId}` | | `200 {cart, checkout, warnings}` |
| `POST /pos/carts/{id}/payments/{paymentId}/cancel` | | `200 {cart, checkout, warnings}` |

- **`checkout`**, on every cart answer: `{total, paid, balance, cashDue, change, cashRounding, settled, payments}`. `balance` is what is left to pay exactly, `cashDue` what is left in cash, rounded to $0.05; `change` and `cashRounding` are set once cash settles the cart. A payment: `{id, paymentNo, tenderType: {id, code, name, kind}, amount, reference, bank, cardLast4, status ("PENDING" | "APPROVED" | "DECLINED" | "CANCELLED" | "TIMED_OUT" | "VOIDED"), terminalMessage, employeeId, createdAt, voidedAt}`. Nothing is stored but the payments: `checkout` is worked out from the approved ones each time.
- **Paying**: `amount` above 0 (`MUST_BE_POSITIVE`; negative is `TOO_SMALL`), at most 2 decimals, at most 1,000,000.00. Only cash gives change: any other tender above `balance` is `422 amount: CHANGE_NOT_ALLOWED` (`params.balance`). By kind:
  - **Cash**: in whole nickels (`NOT_WHOLE_NICKELS`, `params.multiple`), on a register with a drawer (`tenderTypeId: NO_CASH_DRAWER`). When the cash covers `cashDue` the cart is settled, `change` is the excess and `cashRounding` the rounding (positive when rounded up). A cash payment of 0 settles a balance that rounds to 0 (under 3 cents).
  - **Cheque**: `reference` (its number) and `bank` required. Above the store's `chequeLimit` (§13j): `422 amount: CHEQUE_LIMIT_EXCEEDED` (`params.limit`), unless the cashier holds `pos.cheque.overLimit` or sends the payment again with an `approval` (§13o) of an employee who does; the approver is recorded on the payment. Refunds are never limited.
  - **Card** (standalone: the amount is typed on the terminal): `reference` (the approval code) and `cardLast4` (exactly 4 digits, `INVALID_VALUE`) required.
  - **Card, when `settings.cardTerminal` (§13z) isn't `NONE`**: send `{tenderTypeId, amount}` alone, for a refund too (`reference` and `cardLast4` are `NOT_APPLICABLE`). The payment comes back `PENDING`: see "A card on the terminal" below.
  - **On account**: to the cart's customer, within their credit limit (§13s); `reference` (their purchase order) optional.
  - A field the tender doesn't take is `NOT_APPLICABLE`. `tenderTypeId`: `INVALID_REFERENCE`, `DISABLED`, `TENDER_NOT_SUPPORTED` (gift cards and store credit, later).
  - `409 EMPTY_CART`, `ALREADY_PAID` (complete it). With an `Idempotency-Key`, a retry takes nothing more and answers the cart as it is (`Idempotent-Replayed: true`).
- **A card on the terminal** (`settings.cardTerminal` not `NONE`): read `GET .../payments/{paymentId}` about every second until its `status` isn't `PENDING`. `APPROVED` has its `reference` and `cardLast4`; `DECLINED` and `TIMED_OUT` say why in `terminalMessage` (the terminal's words, not translated) and count for nothing: pay again. `POST .../cancel` calls a pending one off (`CANCELLED`; `409 PAYMENT_NOT_PENDING`, `params.status`, when the terminal answered first). While one is pending, paying, completing, changing, suspending or voiding the cart is `409 PAYMENT_PENDING` (`params.paymentId`). After a restart, `GET /pos/carts/current` still has it: go on reading it. A void the terminal refuses is `409 VOID_REFUSED`: the payment stays approved.
  - **`MOCK`** (the only terminal yet, for development) charges nobody: approved after 5 seconds, `reference` `MOCK-` and 6 digits, `cardLast4` `0000`. Exact amounts, paid or refunded, answer otherwise: `1.01` declined, `1.02` never answered (`TIMED_OUT` after 30 seconds), `1.03` approved but its void refused.
- **Voiding a payment** (void a card one on the terminal too): `404 NOT_FOUND`, `409 PAYMENT_NOT_APPROVED` (`params.status`). The voided payment stays in `payments`.
- **Completing**: `409 BALANCE_DUE` (`params.balance`, `cashDue`) until `settled`; `VERSION_CONFLICT` when `version` is given and stale; `EMPTY_CART`. Then, in one transaction:
  - the **receipt number**, gapless per register: `cart.receiptNo`, `0007-000123` (the register's id, then its sequence);
  - the **invoice**, posted to the cart's customer or the store's walk-in, dated the session's business date, with the receipt number as its customer reference: `cart.invoiceId` (on `/sales/posted-invoices`). It moves the stock and posts as any invoice (§13);
  - the **tenders' entry**, `cart.journalEntryId`: each tender's account debited with what was kept (cash on the till, less the change), the receivables credited, the difference on the rounding account; every line with the store's dimension. Its `sourceType` is `pos.transaction`;
  - the **customer ledger** payment, applied to the invoice, and the **sales register** entry (`cart.registerEntryId`, `sourceType` `POS_TRANSACTION`);
  - the cart `COMPLETED`, with `businessDate`, `completedAt`, `completedByEmployeeId`, `invoicedCustomerId`, `paidAmount` (kept in money: paid less change, less what went on account), `changeGiven`, `cashRounding`, and for a sale on account `onAccountAmount`, `accountDueDate`, `accountBalance` (§13s).
  - Refused: `409 POS_SETUP_INCOMPLETE` (`params.missing`: `cashAccountId`, `tenderTypes.<code>.glAccountId`, `roundingAccountId`), `JOURNAL_ENTRY_REFUSED` (`params.problems`), `CART_TOTAL_CHANGED` (`params.invoiceTotal`, `cartTotal`: change the cart so it is priced again), and posting's own (`SALES_SETUP_INCOMPLETE`, `INVENTORY_SETUP_INCOMPLETE`, `PERIOD_CLOSED`, ...). Nothing is kept of a refused completion.
  - Send an `Idempotency-Key`: a retry after a timeout answers the completed cart (`Idempotent-Replayed: true`) and posts nothing twice. Without one, a second call is `409 CART_NOT_OPEN`.
- **Back office**: a finished transaction's payments are `/pos/payments` (`posPayment`), read-only entity routes (§5) under `posAdmin.transaction.read`; a live cart's are among its lines. A completed `posTransaction` shows its completion and payment sections; its tenders' entry opens it from Navigate.

## 13n. POS receipts and the electronic journal

Receipts for completed carts and the store's electronic journal (docs/ARCHITECTURE.md §33.14, §33.15 step 4e). The till's routes take a POS session's token and the workstation's `X-Device-Key`, like the cart (§13l).

| Route | Permission | Body / query | Answer |
| --- | --- | --- | --- |
| `POST /pos/carts/{id}/receipts` | `pos.sale.make`; a copy `pos.receipt.reprint` or an approval (§13o) | `{gift, language, columns, approval}`, all optional | `{print, receipt, layout, printer, escpos}` |
| `GET /pos/journal` | `pos.report.read` | `?registerId=&sessionId=&employeeId=&status=&from=&to=&receiptNo=&cursor=&limit=` | `{data, cursor, complete}` |
| `GET /pos/transactions/{id}/receipt` | `posAdmin.transaction.read` (back office) | `?gift=&language=&columns=` | `{receipt, layout, prints}` |

- **Printing** records the print: the first of a kind (`RECEIPT`, or `GIFT` with `"gift": true`) is the original, every later one of that kind a copy (`print.copy` true), marked COPY at the top and the bottom, and refused without `pos.receipt.reprint` (`403 PERMISSION_DENIED`: send a supervisor's approval, §13o). Call it once right after `complete` for the original. A completed cart of the till's store only: `404 NOT_FOUND`, `409 NOT_COMPLETED` (`params.status`). `422`: `gift` `INVALID_TYPE`, `language` `INVALID_VALUE` (`fr`, `en`), `columns` `TOO_SMALL` / `TOO_LARGE` (32 to 64), `UNKNOWN_FIELD`. With an `Idempotency-Key`, a retry answers the same print (`Idempotent-Replayed: true`).
- **`print`**: `{id, printNo, kind, copy, language, registerId, employeeId, approvedByEmployeeId, printedAt}`.
- **`receipt`**, the model: `{receiptNo, kind, copy, language, currencyCode, company: {name, addressLines, phone, gstNumber, qstNumber}, store: {code, name, addressLines}, registerCode, sessionNo, businessDate, completedAt ("2026-12-16 14:05", the company's time zone), cashier: {employeeNo, name}, salesStaff (null when the cashier), customer: {customerNo, name} (null for the walk-in), lines: [{lineNo, productNo, description, quantity, unitCode, unitPrice, amount, discountPercent, discount, returnOf, isReturn, isPriceAdjustment, priceDate}], discountPercent, discount, subtotal, taxes: [{code, label, registrationNo, amount}], total, tenders: [{code, name, kind, amount, detail}], paid, change, cashRounding, header, footer, returnPolicy, barcode: {format: "CODE128", data}, postVoidOf, account, taxExemption}`. `account` (null but on a sale on account's or a payment on account's receipt, never on a gift receipt): `{amount, dueDate, balance, payment}`, §13s. `taxExemption` (null without one, and on a gift receipt): `{name, number, holder}`, §13t. `isReturn` marks a return line (`returnOf` its receipt number, null without a receipt); `isPriceAdjustment` a price adjustment (`returnOf` its receipt) and `priceDate` a sale line at a past price (§13r); `postVoidOf` the receipt a post-void undoes (§13q). A line's `amount` is quantity x unit price; `discount` (null: none) is what came off it, its own discount and its share of the cart's, `discountPercent` its own percentage when given as one; the receipt's `discount` and `discountPercent` are the cart's, printed before the subtotal. The approvers are never on the customer's receipt. A gift receipt's `unitPrice`, `amount`, `discount`, `subtotal`, `total`, `paid`, `change`, `cashRounding` are null and `taxes`, `tenders` empty. Language: the one asked, else the customer's, else the company's.
- **`layout`**, what to print: `{columns, elements: [{type, text, bold, large}], plain}`. Send the elements in order: a `text` element is one printed line, already aligned (plain spaces, no trailing ones); print it bold when `bold`, at double width and height when `large` (its text is then at most half the columns); a `barcode` element is the receipt number (`text`) as CODE128; cut after the last one. `plain` is the whole receipt as text (a large line's characters spaced out, the barcode as `*number*`) for a preview on screen. `columns`: the one asked, else the workstation's printer (`receiptPrinterWidth` `MM_58`: 32, `MM_80`: 48, `MM_80_512`: 42, §13h), else 48.
- **`escpos`**, the printer's job, base64: send its bytes as they are, nothing to add. The server wrote all of it: the reset, code page 16 (Windows-1252, for the accents), bold and double size, the barcode, the cut, and the cash drawer's kick (first, so it opens while the paper prints) on an original receipt with a payment whose tender type has `opensDrawer` (cash and cheques unless changed, §13j; only cash before 2026-12-23) when the workstation's `cashDrawer` is `RECEIPT_PRINTER`; a copy or a gift receipt never opens it. Text never carries a printer command (a control character prints as a space).
- **`printer`**, where the bytes go, the workstation's receipt printer: `{queue, address}`, one of the two set. `queue`: a print queue on this computer; hand it the bytes raw (on macOS `lp -d <queue> -o raw`, run without a shell). `address`: `host:port` (port 9100 when the workstation names none); open a TCP connection and write the bytes. `null`: no receipt printer, show `layout.plain` instead.
- **The journal**: the till's store's `COMPLETED` and `VOIDED` transactions, newest first; never an open or suspended cart. Filters: `registerId`, `sessionId`, `employeeId` (who completed or voided it), `status` (`COMPLETED`, `VOIDED`), `from` and `to` (business dates), `receiptNo` (exact). `limit` 1 to 200 (default 50); pass `cursor` back for the next page while `complete` is false. A bad value is `422 INVALID_VALUE` on its name (`to: BEFORE_FROM`). A row: `{id, receiptNo, status, businessDate, register: {id, code}, sessionId, sessionNo, completedAt, voidedAt, employee: {id, employeeNo, name}, voidReasonCode, voidApprovedBy: {id, employeeNo, name}, customer: {id, customerNo, name}, discountTotal, discountsApproved, total, paidAmount, changeGiven, cashRounding, tenders: [{code, kind, amount}], invoiceId, registerEntryId, prints}`. `discountTotal` is what came off the lines and the cart; `discountsApproved` true when any of it took an approval. Reprint from a row with `POST /pos/carts/{id}/receipts`.
- **Back office**: the preview answers the same receipt and layout, always marked COPY and recorded nowhere, with `prints` (every print so far). `/pos/receipt-prints` (`posReceiptPrint`) lists the prints, read-only (`posAdmin.transaction.read`); a transaction's history shows each as `RECEIPT_PRINTED`.

## 13o. POS approvals, discounts and price overrides

What a cashier may not do alone, done with a supervisor's employee number and PIN at the same till (docs/ARCHITECTURE.md §32.7, §33.15 step 4f). There is no approval route: the refused request is sent again with an `approval` in its body.

```json
PATCH /pos/carts/42
{ "version": 3, "lines": [ { "id": 77, "discountPercent": "20", "discountReasonCode": "DISC" } ],
  "approval": { "employeeNo": "S-1", "pin": "1234" } }
```

- **`approval`**: `{employeeNo, pin}`, both strings (`REQUIRED`, `INVALID_TYPE`, `TOO_LONG`, `UNKNOWN_FIELD` under `approval.`). The approver must be enabled, have a PIN, be allowed at the till's store and have a POS role giving what is asked; anything else, a wrong PIN included, is `422 approval: INVALID_APPROVAL`, and nothing says which. Each failure counts on the till's sign-in throttle (`429 LOGIN_RATE_LIMITED`, §13i) and on the approver's staff ID. The PIN is never part of an idempotency key's body: a retry with or without it is the same request.
- **One approval per request**: when a save asks for permissions and limits at once (a return and a discount), one approver must give all of it: hold every missing permission (else `INVALID_APPROVAL`) and have limits covering the rest (else `APPROVER_LIMIT_EXCEEDED`).
- **An approval with nothing to approve is ignored**: the cashier's own permission or limits cover it, so it isn't checked. Send one only after a refusal, or when the till already knows (`employee.limits`, §13i).
- **Who is recorded**: the cashier stays the one who did it (`employeeId`, `voidedByEmployeeId`...); the approver is on the row (`approvedByEmployeeId`, `voidApprovedByEmployeeId`, `discountApprovedByEmployeeId`, a movement's `approvedBy`) and in the history.

**Permissions an approval stands in for** (`403 PERMISSION_DENIED` without one): voiding a cart with lines (`pos.transaction.void`, §13l), a receipt copy (`pos.receipt.reprint`, §13n), a paid out (`pos.cash.paidOut`) and a no sale (`pos.cash.noSale`, §13k). The approver's POS role must give that permission.

**Discounts and price overrides on the cart**, as on a sales invoice (§13e):

- A line: `discountPercent` **or** `discountAmount` (for the line) with `discountReasonCode` (an enabled `DISCOUNT` reason code); a `unitPrice` other than `listPrice` with `priceOverrideReasonCode` (an enabled `PRICE_OVERRIDE` one). The cart: `discountPercent` or `discountAmount` with `discountReasonCode`, spread over the lines (`orderDiscountAmount` on each). `lineAmount` is after both; `lineDiscountTotal` and `orderDiscountTotal` say what came off; `subtotal` and the taxes are on what is left. Refusals: `DISCOUNT_PERCENT_AND_AMOUNT`, `NOTHING_TO_DISCOUNT`, `DISCOUNT_EXCEEDS_AMOUNT`, `REQUIRED`, `UNKNOWN_REASON_CODE`.
- **A price override stays** while its line has `priceOverrideReasonCode`, through scans and a resume that reprice the cart; set the reason to null and the line follows the list price again. A `unitPrice` equal to the list price clears the reason.
- **Limits**: the cashier's POS role's (§13f). Above them the save is refused, nothing kept: `422 APPROVAL_REQUIRED` on each field that asks too much (`lines[i].discountPercent` or `discountAmount`, `lines[i].unitPrice` for a price below the list or a net price below cost, `discountPercent` or `discountAmount` for the cart), with `params` `what` (`LINE_DISCOUNT`, `PRICE_OVERRIDE`, `DOCUMENT_DISCOUNT`, `BELOW_COST`), `value` and `limit` in percent (no figures for `BELOW_COST`: the cost is never told). A line's discount is counted in percent of quantity x unit price, the cart's in percent of the sale lines after their own discounts (what is brought back doesn't count). A discount given in percent is compared as given, whatever the cents round to; one given as an amount may be what the limit's percentage rounds to.
- **With an approval**, the approver's limits are checked instead: what they don't cover is `APPROVAL_REQUIRED` with their limits, plus `approval: APPROVER_LIMIT_EXCEEDED` (`params.employeeNo`). Approving limits takes `pos.sale.make`.
- **A price that dropped** since a discount was approved makes it ask again, on the next scan or when a held cart is resumed: both take an `approval` as the `PATCH` does. Refused, nothing changes: the scan isn't added, the cart stays suspended.
- **A percentage in place of an amount** is a new discount, checked again.
- **What was approved stays** while it doesn't grow: a line of the same product at a unit price no lower and a discount no larger in percent (more units at the same percentage keep it), the cart's discount no larger in percent. It keeps its approver; more is asked again. A line or cart discount within the cashier's own limits clears the approver.
- **Completing** posts the discounts and overrides with their reason codes on the invoice (§13m), as a back-office invoice does.

## 13p. POS returns with a receipt, and refunds

Goods brought back at the till on their receipt (docs/ARCHITECTURE.md §33.10, §33.15 step 5a). Till routes: a POS session's token, the workstation's `X-Device-Key`, `pos.sale.make`.

**Find the receipt**: `GET /pos/receipts?receiptNo=&customerId=&date=&total=&limit=` lists the company's completed transactions, any store, newest first (`{data: [{id, receiptNo, businessDate, completedAt, store, register, customer, total, lines}]}`). `GET /pos/receipts/{id}` answers `{receipt, late, lines}`: each line sold (`id`: its posted invoice line's, not the cart line's) with `remaining` (what may still come back) and `refundable` (what all of it gives back, taxes included); `late` when the receipt is past the till's store's return days.

**Bring lines back** into the register's open cart:

```json
POST /pos/carts/42/returns
{ "version": 3, "lines": [ { "lineId": 881, "quantity": "1", "locationId": 2 } ],
  "approval": { "employeeNo": "S-1", "pin": "1234" } }
```

- `lineId` is the receipt's line, by its `id` in `GET /pos/receipts/{id}`; `quantity` defaults to 1; `locationId` (a location of the store's site, a defective shelf too) defaults to the cart's. A line already brought back to the same place takes the quantity on. Answers as `PATCH` (`{cart, checkout, warnings}`). A `PATCH` adding `{"lineKind": "RETURN", "returnOfLineId": 881, "quantity": "1"}` does the same.
- A return line (`lineKind: RETURN`) takes the original line's product, description, unit, tax category and sales staff; its `unitPrice` is what remains of the price paid per unit, and its `lineAmount` and `taxAmount` are **below zero**: the original taxes, in proportion, the last units taking exactly what remains. The cart's totals go below zero.
- Refusals (`422`): `lines[i].returnOfLineId: NOT_RETURNABLE` (not a sale line of a completed receipt), `lines[i].quantity: RETURN_EXCEEDS_SOLD` (`remaining`, `lineNo`), `lines[i].locationId: LOCATION_OF_ANOTHER_SITE` or `LOCATION_DISABLED`, `NOT_APPLICABLE` on a return line's discount or override, and on the cart's discount when the cart has no sale line. Sales and returns may share a cart (§13q).
- **Permissions**: `pos.return.make` for each line added or grown, `pos.return.late` too past the return days. Without them `403 PERMISSION_DENIED`; send again with an `approval` (§13o) from one employee holding both. The approver is the line's `approvedByEmployeeId`. Returns without a receipt: §13q.

**Refund**: `POST /pos/carts/{id}/payments` as for a sale (§13m), `amount` being what is handed back (positive; stored and answered below zero). The checkout's `balance` and `cashDue` are below zero; cash is in whole nickels and never more than is due (`amount: REFUND_EXCEEDS_DUE`, `params.due`); `tenderTypeId: TENDER_NOT_REFUNDABLE` for a tender type that doesn't refund. The tender types the original receipts were paid with take back up to what they kept; another one, or more, needs `pos.refund.otherTender` (`403 PERMISSION_DENIED`, then an `approval` in the payment's body). Any card may take a card refund.

**Complete** (`POST .../complete`) as a sale: the cart becomes a receipt with `invoiceId` null, and posts a credit note per original invoice and location (`customerReference` the return's receipt number), the stock back at its cost, the refund in the customer ledger (`REFUND`), the tenders' entry and a sales register entry below zero. `409 NOT_RETURNABLE` or `CART_TOTAL_CHANGED` when something changed meanwhile (another till returned the same goods): change the cart to price it again.

**The receipt** (§13n) prints a return line at what it gives back with "Return - receipt ..." under it (`lines[i].returnOf`); refund tenders show below zero.

## 13q. POS exchanges, post-voids and returns without a receipt

Docs/ARCHITECTURE.md §33.10, §33.15 step 5b. Till routes as in §13p.

**Exchanges**: sale lines and return lines in one cart. The cart's discount (`discountPercent` or `discountAmount`) comes off the sale lines only; return lines take none (`orderDiscountAmount` 0). The total is either way: above zero it is paid, below zero refunded (§13p), and an even exchange needs no payment. Completing posts an invoice for the sale lines (`invoiceId`) and a credit note per original invoice and location for the returns; each is settled in full in the customer ledger (a `PAYMENT` of the invoice, a `REFUND` of each credit note); one sales register entry for the net. `journalEntryId` is null when no tender moved. On a refund, the original receipts' tender types take back up to what they kept; the part of the refund from returns without a receipt may go to any tender.

**Returns without a receipt**: on the returns route a line names a product instead of a receipt line, by `code` (what a scan takes: product number or barcode; a barcode's quantity multiplies) or `productId`:

```json
POST /pos/carts/42/returns
{ "version": 3, "lines": [ { "code": "P-3", "quantity": "1", "locationId": 2 } ],
  "approval": { "employeeNo": "S-1", "pin": "1234" } }
```

- Exactly one of `lineId`, `code`, `productId` per line (`422 lines[i]: ONE_OF`); `lines[i].code: UNKNOWN_CODE`, `lines[i].productId: NOT_FOUND`. The line is in the code's unit (a barcode's, else the sales unit; `productId`: the sales unit), priced from the lowest price per the price unit in that unit, its quantity within the unit's decimals; the same product in the same unit to the same place takes the quantity on. A return with a receipt is always in the unit the line was sold in, at its ratio. A `PATCH` adding `{"lineKind": "RETURN", "productId": 9, "quantity": "1"}` (no `returnOfLineId`) does the same.
- Needs `pos.return.noReceipt` (`403 PERMISSION_DENIED`, then an `approval`).
- Priced at the **lowest regular price** of the product over the store's last `noReceiptPriceDays` (the price on the window's first day counted), never more than today's; taxed at today's rates where the cart is supplied; `lineAmount` and `taxAmount` below zero. `NOT_PRICED` in another currency.
- Completing posts one credit note per location naming no invoice, to the cart's customer (the walk-in if none); the stock comes back at the location's average cost.
- The receipt prints "Return - no receipt" under the line.

**Post-voids**: a receipt undone at the same till, the same day:

| Route | Permission | Body | Answer |
|---|---|---|---|
| `POST /pos/receipts/{id}/post-void` | `pos.sale.make`, then `pos.transaction.postVoid` or an approval (§13o) | `{reasonCode, approval}` | `201 {cart, checkout, warnings}` |

- `reasonCode` an enabled `VOID` reason code (`422 reasonCode: REQUIRED`, `UNKNOWN_REASON_CODE`).
- Refused: `404` (no such receipt at this store), `409 OTHER_REGISTER` (it was rung on another register), `409 SESSION_CLOSED` (its drawer session has closed: return it instead), `409 NOT_A_SALE` (it has return lines), `409 ALREADY_RETURNED` (some of it came back already; a price adjustment doesn't count, the post-void then gives back what remains), `409 CART_ALREADY_OPEN` (the register has an open cart), `409 NO_OPEN_SESSION`.
- It opens the register's cart: every sale line of the receipt as a `RETURN` of all of it, the receipt's customer, `postVoidOfId`, `postVoidReasonCode`, `postVoidApprovedByEmployeeId`. Its lines and header can't change (`409 POST_VOID_LOCKED`, `params.postVoidOfId`, on `PATCH`, scans, returns and suspend); it may be voided.
- **Refund**: only to the receipt's tender types (`422 tenderTypeId: NOT_AN_ORIGINAL_TENDER`), each up to what it kept less what this cart gave back on it (`422 amount: REFUND_EXCEEDS_TENDER`, `params.left`, `params.code`); no approval needed. Complete as any return: the original invoice is credited in full (`status` `CANCELLED`).
- The receipt prints "POST-VOID" and "Post-void of receipt ..." (`receipt.postVoidOf`); the X and Z reports count it under `sales.postVoids`, not `returns`.

**Back office, credit notes**: `GET /sales/posted-invoices/{id}/creditable-lines` (`sales.invoice.read`) answers what each line of a posted invoice may still be credited, for picking `creditedLineId` (§13e): `{invoiceId, invoiceNo, status, lines: [{id, lineNo, productId, description, quantity, lineAmount, remaining, creditableAmount, creditableTax, creditableTotal}]}`, the amounts for all of `remaining`. `404 NOT_FOUND`; `409 NOT_AN_INVOICE` for a credit note.

## 13r. POS price adjustments and past prices

Docs/ARCHITECTURE.md §33.10, §33.15 step 5c. Till routes as in §13p.

**Price adjustments**: the price of something sold has dropped since; the customer gets the difference back on the units they still hold.

```json
POST /pos/carts/42/price-adjustments
{ "version": 3, "lines": [ { "lineId": 1871 } ],
  "approval": { "employeeNo": "S-1", "pin": "1234" } }
```

- `lineId` is a sale line of a completed receipt (as on the returns route, §13p). The route adds a `PRICE_ADJUSTMENT` line per receipt line, and keeps one already in the cart. A `PATCH` adding `{"lineKind": "PRICE_ADJUSTMENT", "returnOfLineId": 1871}` does the same. Answers `{cart, checkout, warnings}`, as `PATCH`.
- The server prices it: `quantity` is the units still held (sold, less returned, less this cart's returns of the line), `priceUnitPrice` today's price, `unitPrice` the drop per unit, `lineAmount` and `taxAmount` below zero. What was paid is what remains of the invoice line (after its discounts and earlier credits) per unit held, so a later return gives back the adjusted price, and a second drop may be adjusted again. Its taxes are those charged, pro rata. Don't send `quantity` (`READ_ONLY`) or `locationId` (`NOT_APPLICABLE`: no goods move). No reason code.
- Refusals (`422 lines[i].returnOfLineId`): `NOT_RETURNABLE` (not a sale line of a completed receipt), `ALREADY_ADJUSTED` (a second adjustment of the line in the cart), `NOTHING_HELD` (every unit came back), `NO_PRICE_DROP` (`params.paid`, `params.price`: today's price isn't below what was paid), `NOT_PRICED` (priced in another currency), `PRICE_ADJUSTMENT_EXPIRED` (`params.receiptNo`, `params.days`: past the store's `priceAdjustmentDays` from the receipt's business date; **no approval lifts it**).
- Needs `pos.price.adjust`: without it `403 PERMISSION_DENIED`, then send again with an `approval` (§13o). One approval covers everything the save asks (returns, limits, past prices). The approver is the line's `approvedByEmployeeId`.
- Adjustments, returns and sales may share a cart. Refunds follow the returns' rules (§13p): the receipt's tenders, another one with `pos.refund.otherTender`.
- Completing credits the original invoice with a `PRICE` credit note line (`creditKind: PRICE`, no stock moves). The receipt prints "Price adjustment - receipt ..." under the line (`isPriceAdjustment`). The X and Z reports count it under `sales.priceAdjustments`.

**Past prices**: a sale line at the price of an earlier date (honouring an ad, a quote or a flyer).

```json
PATCH /pos/carts/42
{ "version": 4, "lines": [ { "id": 311, "priceDate": "2026-12-07", "priceDateReasonCode": "OLDAD" } ],
  "approval": { "employeeNo": "S-1", "pin": "1234" } }
```

- `priceDate`: any day before today (`422 lines[i].priceDate: DATE_IN_FUTURE`). `priceDateReasonCode`: a `PAST_PRICE` reason code, required with it (`REQUIRED`, `UNKNOWN_REASON_CODE`); a reason without a date is `NOT_APPLICABLE`. Sending today's date, or `null`, clears both: the line is at today's price again. Also on `POST /pos/carts` lines. Not on return or adjustment lines (`NOT_APPLICABLE`).
- The line takes the product's price on that date as its `listPrice` and `unitPrice`: it is not a price override, and discounts are measured from it. It is always checked against the cost: below it, `422 lines[i].unitPrice: APPROVAL_REQUIRED` (`params.what: BELOW_COST`) for a cashier who may not sell below cost.
- Dating a line, or changing its date, needs `pos.price.historical` (`403`, then an `approval`). The approver is kept in `priceDateApprovedByEmployeeId`, apart from `approvedByEmployeeId` (the limits').
- A dated line keeps its date through every save, suspend and resume. A scan of the same product adds a new line at today's price rather than to it.
- Completing posts `priceDate` and `priceDateReasonCode` on the invoice line (read only on `/sales/invoices` and `/sales/posted-invoices` lines). The receipt prints "Price of 2026-12-07" under the line (`priceDate`).
- `PAST_PRICE` is a new reason code kind (`/pricing/reason-codes`).

## 13s. POS sales on account

Docs/ARCHITECTURE.md §33.15 steps 7c1, 7c2 and 7d. A customer with a credit limit (§13, customers: `creditLimit`, `paymentDays`) charges a sale to their account at the till: an `ON_ACCOUNT` tender type (the `pos` profile's `ACCOUNT`, §13j) paid like any other (§13m), for all of the cart or for what is left after other tenders.

- **Paying on account**: `POST /pos/carts/{id}/payments {tenderTypeId, amount, reference}`, `reference` the customer's purchase order (optional, printed under the tender); `bank`, `cardLast4` `NOT_APPLICABLE`; never above `balance` (`CHANGE_NOT_ALLOWED`). The cart needs its own customer, not the store's walk-in: `422 tenderTypeId: CUSTOMER_REQUIRED` (choose the customer before paying; a cart with payments can't change). On a cart below zero it is a refund to the account (below).
- **The credit check**: the customer's open balance, plus what this cart already put on account, plus `amount`, against their `creditLimit`. Refused, `422`: `tenderTypeId: NO_CREDIT_ACCOUNT` (`params.customerNo`) when the customer has no limit; `amount: CREDIT_LIMIT_EXCEEDED` (`params.customerNo, limit, balance, amount, available`) when it would go over. Either is lifted by `pos.account.overLimit` (a cashier who holds it is never refused) or by sending the same payment again with an `approval` (§13o) of an employee whose POS role holds it; the approver is recorded on the payment.
- **Completing** (§13m) checks again, the customer locked: when the balance moved since (another till, a back-office invoice) and no on-account payment of the cart was approved, `409 NO_CREDIT_ACCOUNT` or `CREDIT_LIMIT_EXCEEDED` (same params): void the payment on account and take it again with an approval. Then:
  - the invoice is due on the customer's terms: `paymentDays`, else the sales setup's default, else 30 (its `dueDate` on `/sales/posted-invoices`);
  - the customer ledger's payment is what was paid in money, applied to the invoice, which stays open for the rest; all on account, no payment entry at all;
  - the tenders' entry debits the tenders taken and credits receivables with that money only (none at all when everything went on account: `cart.journalEntryId` null); the register entry's `onAccount` is the amount, `paid` the money;
  - the cart keeps `onAccountAmount`, `accountDueDate` and `accountBalance` (the customer's balance just after), so every print of its receipt, a copy later too, shows the figures of the counter.
- **The receipt** (§13n): the on-account tender with `PO ...` under it, then the due date, the account's balance and a line for the customer's signature; `receipt.account` is `{amount, dueDate, balance}`.
- **X and Z reports** (§13k): on account shows under its tender type with what it took; it isn't counted at the close.
- **Given back to the account** (step 7c2): a return, post-void or price adjustment is refunded on `ON_ACCOUNT` like on any tender (§13p), up to what the receipts' on-account tenders still hold (more needs `pos.refund.otherTender`, as any tender). A return cart without a customer takes the customer of the first receipt brought back. Completing posts the credit notes, each applied to its invoice's open amount, and writes no ledger refund for what went to the account: what the customer owes goes down, or stays as a credit on their account when the invoice was paid. No money moves for it: no tenders' entry for that part. The cart keeps `onAccountAmount` below zero and `accountBalance`; the receipt prints the balance (no due date, no signature).
  - **The account first**: while the receipts' on-account tenders still hold something, a refund on any other tender is `422 tenderTypeId: ACCOUNT_FIRST` (`params.left`, what the account still holds), unless the cashier holds `pos.refund.otherTender` or sends an `approval`. Give back on the account, then what was paid in money on its own tenders.
  - A post-void of a sale on account goes back to the account like its other tenders (exactly, §13q).
- **Payments on account** (step 7d): a cart that only takes money toward a customer's account.
  - **Starting one**: `POST /pos/carts {customerId, accountPayment}` (or `accountPayment` set by `PATCH` on an open cart without lines). `accountPayment` is what the customer pays; the cart's `total` is that amount, it has no lines. Refused, `422`: `customerId: CUSTOMER_REQUIRED` without a customer or with the store's walk-in; `accountPayment: MUST_BE_POSITIVE`; `accountPayment: ACCOUNT_PAYMENT_ALONE` when the cart has lines, or lines are added to it (scans included). Set `accountPayment` to null to make it an ordinary cart again. Any customer may pay, with or without a credit limit, and may pay more than they owe.
  - **Paying** (§13m): any tender but `ON_ACCOUNT` (`422 tenderTypeId: NOT_ON_ACCOUNT`); cash gives change, a cheque has the store's cheque limit. No `pos` permission beyond `pos.sale.make`.
  - **Completing** (§13m): no invoice (`cart.invoiceId` null). The customer ledger gets a `PAYMENT` entry applied to the customer's open entries, the oldest due date first (as a back-office payment without applications, §13 payments); what is left stays open as a credit on the account. The tenders' entry debits the tenders taken and credits receivables (the sales setup's account) with the payment. The register entry has no sale: `total` 0, `paid` the money kept, `onAccount` the payment below zero. The cart keeps `accountPayment` and `accountBalance` (the balance just after, below zero for a credit). `409 CUSTOMER_REQUIRED` when the customer went away meanwhile.
  - **The receipt** (§13n): "Payment on account" and its amount instead of lines, no subtotal or taxes, the total, the tenders, the change, then the account's balance; `receipt.account` is `{amount: null, dueDate: null, balance, payment}`.
  - **Undoing one**: a payment receipt can't be post-voided (`409 ACCOUNT_PAYMENT_RECEIPT`); before completion, void its payments and the cart.
  - **X and Z reports** (§13k): payments are not sales: `sales.transactions` and `sales.total` leave them out, `sales.accountPayments: {transactions, total}` counts them; their cash is in the drawer's expected cash like any other.

## 13t. POS tax exemptions

Docs/ARCHITECTURE.md §19.7 and §33.15 step 8b. The types and the customer's exemption on file are in §13g ("Tax exemptions"). Any cashier may give one: no permission beyond `pos.sale.make`, no approval.

- **The cart's fields**: `taxExemptionCode` (a type's code, `_refs` gives its name), `taxExemptionNumber` (the certificate's number), `taxExemptionHolder` (whose certificate it is, for a walk-in or when it isn't the customer's), in the start body (`POST /pos/carts`) and by `PATCH`. The type's taxes come off every line: `gstAmount` and the like are 0 for those kinds.
- **Filled by the server**: a new cart with a customer takes the customer's exemption while it holds today and its type is enabled; changing the customer takes the new one's, or none (the walk-in has none), unless the cashier changed the exemption. One the cashier gives or clears stays. Show the fields; nothing to compute in the client.
- **Refused**, `422`: `taxExemptionCode: REQUIRED` (a number or holder without a type), `UNKNOWN_TAX_EXEMPTION`, `TAX_EXEMPTION_DISABLED` (a disabled type newly chosen), `NO_TAX_TO_EXEMPT` (a payment on account, §13s); `taxExemptionNumber: REQUIRED` when the type requires one (`FIRST_NATIONS`); `taxExemptionHolder: REQUIRED` without a customer or for the store's walk-in.
- **Completing** (§13m): the cart's invoice carries the exemption (`/sales/posted-invoices`, and the `salesTaxExemptions` report, §13g); the credit note of the returns without a receipt too. Lines returned with a receipt, and a post-void, give back the taxes as their sale charged them, exempt or not.
- **The receipt** (§13n): after the taxes, "Tax exempt: {type}", "No. {number}" and the holder; `receipt.taxExemption` is `{name, number, holder}` (null without one, and on a gift receipt).
- **X and Z reports** (§13k): `sales.taxExempt: {transactions, total}`, the completed carts with an exemption and their total before tax.

## 13u. POS quotes

Docs/ARCHITECTURE.md §33.8 and §33.15 step 9c (since 2026-12-23, V39). A quote is the cart itself, marked with a toggle: saved and printed instead of paid, found later from any store, and sold by switching the toggle off. It reserves nothing. No permission beyond `pos.sale.make`.

| Route | Body | Answer |
| --- | --- | --- |
| `PATCH /pos/carts/{id}` | `{version, isQuote: true \| false}` (also in `POST /pos/carts`) | `{cart, checkout, warnings}` |
| `POST /pos/carts/{id}/quote` | `{note, version}`, optional | `{cart, checkout, warnings}`, the cart now `QUOTE` |
| `GET /pos/carts/quotes?quoteNo=&customerId=&from=&to=&limit=` | | `{data: [...], complete}`, the company's saved quotes, newest first |
| `POST /pos/carts/{id}/resume` | | a saved quote back on this register, at any store |
| `POST /pos/carts/{id}/receipts` | `{language, columns}` | the quote's printout (§13n) |
| `POST /pos/carts/{id}/void` | as §13l | a saved quote voided |

- **The cart's fields**: `isQuote`, `quoteNo` (given at the first save, `Q` + the store's id on 4 digits + 6 digits: `Q0003000042`; kept once the quote is sold), `quotedAt`, `quotedByEmployeeId`, `quotedOn` (the session's business date at the last save); a line's `quotedOn` (its price is the quote's). `status` may be `QUOTE`.
- **While `isQuote` is true**: the cart needs a customer other than the store's walk-in (`422 customerId: QUOTE_CUSTOMER_REQUIRED`) and holds sale lines only (`422 lines[i].lineKind` or `accountPayment: NOT_IN_A_QUOTE`). Paying, completing and suspending are `409 CART_IS_QUOTE`: save it instead, or switch it back to a sale.
- **Saving**: `409 NOT_A_QUOTE` (toggle off), `EMPTY_CART`, `VERSION_CONFLICT`; the usual `CART_NOT_OPEN`, `CART_OF_ANOTHER_REGISTER`. The register is then free for another cart. Print right after with the receipts route.
- **Prices hold**: a line's `quotedOn` keeps its `listPrice` as saved on every later save, the sale included, whatever today's price. Changing the line's unit or its price date prices it again (its `quotedOn` goes); a scan of the same product adds a new line at today's price. Taxes are computed on every save at today's rates.
- **The list**: `{id, quoteNo, store: {id, code}, customer: {id, customerNo, name}, note, total, lines (a count), quotedOn, quotedAt, quotedBy: {id, employeeNo, name}}`. Filters optional (`quoteNo` exact; `from`/`to` on `quotedOn`, `422 to: BEFORE_FROM`); `limit` 1 to 200, default 50; `complete` false when there are more. A quote scanned at the till (its barcode is its number) is found with `?quoteNo=`.
- **Another store's quote**: `GET /pos/carts/{id}`, resume, print and void work from any store of the company. Resumed, it moves to this register's store (`storeId`, `locationId`, `placeOfSupply` change). Resumed again later and saved again, it keeps its number.
- **Selling it**: resume, `PATCH {"isQuote": false}`, remove what the customer doesn't take, then pay and complete as any cart (§13m). The receipt prints "From quote {quoteNo}"; the completed cart keeps `quoteNo`. Turning a quote into a customer order comes with step 9d.
- **The printout**: `print.kind` `QUOTE`, never a copy (print it as often as needed, no `pos.receipt.reprint`); "QUOTE" at the top, the quote's number and date, who saved it, the customer, the lines, discounts, taxes and total, "Prices of {date}, held. Taxes as of the sale." No tenders, no return policy; the barcode is the quote's number. `{"gift": true}` is `409 NOT_COMPLETED`. The back office's preview (`GET /pos/transactions/{id}/receipt`) shows it too.
- **Back office**: `/pos/active-carts` shows quotes (`status` `QUOTE`) with a "Quote" section; history `QUOTED`.

## 13v. POS customer orders

Docs/ARCHITECTURE.md §33.8 and §33.15 step 9d1 (since 2026-12-23, V40). A customer order is the cart itself, marked with a toggle: completed, it becomes a customer order (what the customer sees, its own number per store) and one sales order per source location (what the back office prepares and posts, reserved at once). What it is paid when it completes is its deposit (§13w). No permission beyond `pos.sale.make`.

| Route | Body | Answer |
| --- | --- | --- |
| `PATCH /pos/carts/{id}` | `{version, isOrder, fulfillment, requestedDate, deliveryAddressLine1, deliveryAddressLine2, deliveryCity, deliveryProvinceCode, deliveryPostalCode, deliveryCountryCode, lines: [{id, locationId}]}` (also in `POST /pos/carts`) | `{cart, checkout, warnings}` |
| `POST /pos/carts/{id}/complete` | `{version}`, optional | the cart `COMPLETED`, with `customerOrderId` |
| `POST /pos/carts/{id}/receipts` | `{language, columns}` | the order's printout (§13n) |
| `GET /pos/customer-orders`, `/{id}`, `QUERY` | | the customer orders (`posAdmin.customerOrder.read`) |
| `GET /pos/customer-order-lines`, `QUERY` | | their lines (filter on `orderId`) |

- **The cart's fields**: `isOrder`; `fulfillment` `PICKUP` (the default once `isOrder`) or `DELIVERY`; `requestedDate` (informative); the `delivery*` address; `customerOrderId` once completed. A sale line's `locationId` is where its stock comes from (null: the cart's `locationId`, the store's default).
- **While `isOrder` is true**: a customer other than the store's walk-in (`422 customerId: ORDER_CUSTOMER_REQUIRED`), not a quote too (`422 isOrder: NOT_WITH_A_QUOTE`), sale lines only (`422 lines[i].lineKind` or `accountPayment: NOT_IN_AN_ORDER`). A line's `locationId` must be a location of the store's site (`LOCATION_OF_ANOTHER_SITE`), enabled (`LOCATION_DISABLED`) and sellable (`LOCATION_NOT_SELLABLE`). Paying takes a deposit (§13w), never on account; suspending works as for a sale.
- **Delivery**: a cart switched to `DELIVERY` with no address takes the customer's; it needs `deliveryAddressLine1`, `deliveryCity`, `deliveryProvinceCode` and `deliveryPostalCode` (`422 REQUIRED`). Its `placeOfSupply` is `CA-` and the delivery province, so its taxes are the destination's (a pickup is taxed at the store). No country, or `CA`: Canada; elsewhere there is no place of supply and taxes can't be computed (`PLACE_OF_SUPPLY_REQUIRED`).
- **Switched back to a sale** (`isOrder: false`): the order fields and the lines' sources are dropped. Sent to a sale, they are `422 NOT_APPLICABLE`.
- **Completing**: `409 ORDER_CUSTOMER_REQUIRED`, `EMPTY_CART`, `PLACE_OF_SUPPLY_REQUIRED`, `DEPOSIT_BELOW_MINIMUM` (§13w). The cart takes a receipt number, then the customer order (`orderNo`: the store's id on 4 digits + 6 digits, `0003000042`), then a sales order per source location, in the order the sources come. Nothing is invoiced: no `invoiceId`. Without a deposit there is no `journalEntryId` or `registerEntryId` either; the drawer's X and Z reports count the cart in neither transactions nor total.
- **The customer order**: `orderNo`, `status` (`OPEN`; the other statuses come with steps 9e and 9f), `customerId`, `storeId` (its pickup store), `transactionId`, `takenByEmployeeId`, `salesStaffId`, `orderDate` (the session's business date), `fulfillment`, `requestedDate`, the delivery address (a delivery's only), `placeOfSupply`, the tax exemption, `note`, the cart's discount and totals. Its lines: the cart line's product, quantity, unit, prices, discounts and amounts, `sourceLocationId`, `salesOrderId`, `salesOrderLineId`. History `CREATED`.
- **Its sales orders** (`/sales/orders`): `customerOrderId` and `customerOrderNo` set, the cart's prices and discounts, taxed on their own (their totals may differ from the customer order's by a cent when there are several), `locationId` the source, reserved at once. The back office reads and posts them (`POST /sales/orders/{id}/post`, a delivery); they are read-only (`_meta` says so) and closing one is `409 PART_OF_A_CUSTOMER_ORDER`.
- **The printout**: "CUSTOMER ORDER" at the top, the receipt's number, "Customer order {orderNo}", "Pickup at the store" or "Delivery to:" and the address, "Wanted on {date}", the customer, the lines, discounts, taxes and total, the tenders of a deposit (§13w). No return policy.

## 13w. POS deposits on customer orders

Docs/ARCHITECTURE.md §33.8 and §33.15 step 9d2 (since 2026-12-23, V41). A deposit is paid on a customer order in any tender but on account, up to the order's total: on the order's own cart before it completes, or later from a cart of its own. It is not a sale: no invoice; the customer ledger gets a `DEPOSIT` entry (below zero) that the order's invoices apply later (9e), and the tenders' GL entry credits the POS setup's `depositsAccountId` (a liability).

| Route | Body | Answer |
| --- | --- | --- |
| `POST /pos/carts/{id}/payments` | as for a sale (§13m), on an order's cart or a deposit cart | `{payment, cart, checkout}` |
| `POST /pos/carts/{id}/complete` | `{version, approval: {employeeNo, pin}}`, both optional | the cart `COMPLETED`, with `depositAmount` |
| `POST /pos/carts` | `{customerId, depositOrderId, orderPayment}` | a deposit cart (`201`) |

- **With the order**: what the cart's payments kept when it completes (less the cash rounding) is its deposit; less than the total is fine, no `BALANCE_DUE`. Below the store's `minimumDepositPercent` of the order's total, taxes in (rounded to the cent; none: no minimum), completing is `409 DEPOSIT_BELOW_MINIMUM` (params `minimum`, `deposit`) unless the cashier holds `pos.customerOrder.depositOverride` or the body carries an `approval` from someone who does (the cart keeps `depositApprovedByEmployeeId`). Zero is a deposit like any other: below a minimum it needs the approval too.
- **Later**: start a cart with `depositOrderId` and `orderPayment` (its total, like `accountPayment`), no lines. `customerId` defaults to the order's. `422`: `depositOrderId` `REQUIRED` or `NOT_FOUND` or `CUSTOMER_ORDER_NOT_OPEN`; `orderPayment` `REQUIRED`, `MUST_BE_POSITIVE`, `ORDER_PAYMENT_ALONE` (with lines or `accountPayment`), `DEPOSIT_EXCEEDS_BALANCE` (params `balance`, `orderNo`); `customerId` `ORDER_OTHER_CUSTOMER`. It is paid in full like a sale (`409 BALANCE_DUE`), and checked again on completion against the locked order (the same codes, `409`). The completed cart has `customerOrderId` (the order) and `depositAmount`.
- **Never on account**: a payment in the `ON_ACCOUNT` tender on an order's cart or a deposit cart is `422 tenderTypeId: NOT_ON_ACCOUNT`.
- **What it writes**: `409 POS_SETUP_INCOMPLETE` (param `missing`: `depositsAccountId`) when the POS setup has no deposits account. A `DEPOSIT` customer ledger entry (`customerOrderId` set) left out of the customer's balance, ageing, statements and applications; the tenders' GL entry (`journalEntryId`); a register entry (`registerEntryId`, `depositTaken`); the order's `depositTotal`.
- **X and Z reports**: `sales.deposits` (`{transactions, total}`); deposits are not sales (not in `sales.transactions` or `sales.total`), but their tenders, change and cash rounding count in the drawer.
- **The printout**: an order's receipt adds "Deposit", "Deposits to date" and "Left to pay" (as they stood when it printed first: a copy says the same). A deposit cart's titles "DEPOSIT", prints "Customer order {orderNo}" and "Payment on the order" in place of lines.
- **Post-void**: a receipt that took an order or a deposit is `409 ORDER_RECEIPT`.
- **Back office**: the transaction's "order" section shows `depositOrderId`, `orderPayment`, `depositAmount`, `depositApprovedByEmployeeId`; the customer order shows `depositTotal`.

## 13x. POS pickups and deliveries of customer orders

Docs/ARCHITECTURE.md §33.8 and §33.15 step 9e (since 2026-12-23, V42). A `PICKUP` customer order is picked up at the store that took it, line by line as each is ready (its sales order line fully reserved), from a cart of its own. A `DELIVERY` order is posted in the back office (`POST /sales/orders/{id}/post`, §13 sales orders). Either way each sales order's lines make an invoice, and the order's deposits (§13w) pay them first, the oldest first.

| Route | Body | Answer |
| --- | --- | --- |
| `GET /pos/carts/pickup?orderNo=` (or `orderId=`) | | the order: `id`, `orderNo`, `status`, `fulfillment`, `storeId`, `customer`, `total`, `depositTotal`, `depositApplied`, `depositsHeld`, `balance`, `lines` |
| `POST /pos/carts/{id}/pickup` | `{version, orderId, lineIds}` (`lineIds` optional; `orderId` null clears) | the cart, as `GET /pos/carts/{id}` |
| `POST /pos/carts/{id}/complete` | `{version, approval}` as for a sale | the cart `COMPLETED`, with `customerOrderId` |

- **The order's lines**: each with `reserved`, `ready`, `fulfilled` (then `invoiceNo`, `fulfilledOn`) and `heldByCartId` (a pickup cart holding it). `404 NOT_FOUND`.
- **Choosing**: on an empty cart only (`409 PICKUP_ALONE`: no lines, returns, deposit, account payment, order or quote; nor can those be added to it). `409`: `CUSTOMER_ORDER_NOT_OPEN`, `NOT_A_PICKUP` (a delivery), `ORDER_OF_ANOTHER_STORE` (param `storeId`), `ORDER_OTHER_CUSTOMER`, `NOTHING_READY` (no `lineIds` and no ready line). `422 orderId: NOT_FOUND`; `422 lineIds[i]`: `NOT_A_LINE_OF_THE_ORDER`, `LINE_FULFILLED`, `LINE_IN_ANOTHER_CART`, `LINE_NOT_READY`. The cart takes the order's customer, `pickupOrderId`, `pickupTotal` (the invoices it will make, taxes in), `depositApplied` (the deposits held, up to that) and `total` (the rest). Voiding the cart releases its lines.
- **Paying**: as a sale, `ON_ACCOUNT` included for a customer with an account (`NO_CREDIT_ACCOUNT`, `CREDIT_LIMIT_EXCEEDED` and the approval as for a sale on account).
- **Completing**: `409`: `BALANCE_DUE`, `CUSTOMER_ORDER_NOT_OPEN`, `LINE_NOT_READY` (a line lost its stock), `PICKUP_CHANGED` (the invoices or deposits no longer match the cart: choose again). It writes an invoice per sales order, the deposits applied in the customer ledger, one GL entry (`journalEntryId`: the tenders and the deposits account against receivables), a register entry; the order becomes `PARTLY_FULFILLED` or `FULFILLED`, its lines get `invoiceNo` and `fulfilledOn`.
- **A delivery** posted in the back office does the same for its lines: the deposits applied, a GL entry moving them from the deposits account to receivables, the order's status.
- **Deposits applied stay applied**: `POST /sales/customer-ledger/{id}/unapply` (or the application's) on a deposit is `409 DEPOSIT_APPLIED`.
- **X and Z reports**: `sales.pickups` (`{transactions, total, depositApplied}`): not in `sales.transactions` or `sales.total`; their tenders, change and rounding count in the drawer.
- **The printout**: titled "PICKUP", the lines taken, "Invoiced" and "Deposits applied" above the total left to pay. Post-void is `409 ORDER_RECEIPT`.
- **Back office**: the transaction's "order" section shows `pickupOrderId`, `pickupTotal`, `depositApplied`; the customer order `depositApplied`; its lines `invoiceNo`, `fulfilledOn`. `status` is `OPEN`, `PARTLY_FULFILLED`, `FULFILLED` or `CANCELLED` (`PARTLY_READY` and `READY` are gone: readiness is per line, read live).

## 13y. POS changes and the end of customer orders

Docs/ARCHITECTURE.md §33.8 and §33.15 step 9f1 (since 2026-12-23, V43). A customer order's lines are cancelled, and what its deposits hold beyond its open lines given back, from a change cart: an empty cart that takes the order, at any store (only the store that took it when the POS setup's `orderChangesAnyStore` is false). A cancellation is final. Nothing of the order changes until the cart completes: choosing only holds its lines for the cart, and the cart and its payments stay on the server (`GET /pos/carts/current` after a reload).

| Route | Body | Answer |
| --- | --- | --- |
| `POST /pos/carts/{id}/order-change` | `{version, orderId, lineIds, cancelOrder, reasonCode, transferOrderId}` (`orderId` null clears) | the cart, as `GET /pos/carts/{id}` |
| `POST /pos/carts/{id}/payments` | as for a refund (a positive `amount` given back) | the checkout |
| `POST /pos/carts/{id}/complete` | `{version, approval}` | the cart `COMPLETED`, with `customerOrderId` |

- **Choosing**: on an empty cart only (`409 CHANGE_ALONE`). `409`: `CUSTOMER_ORDER_NOT_OPEN` (an order open, or `FULFILLED` still holding deposits), `ORDER_OF_ANOTHER_STORE`, `ORDER_OTHER_CUSTOMER`, `LINE_IN_ANOTHER_CART` (with `cancelOrder`); `NOTHING_TO_CHANGE` at completion (since 9f2). `422`: `orderId NOT_FOUND`; `lineIds[i]`: `NOT_A_LINE_OF_THE_ORDER`, `LINE_FULFILLED`, `LINE_CANCELLED`, `LINE_IN_ANOTHER_CART`; `reasonCode`: `REQUIRED`, `UNKNOWN_REASON_CODE` (an enabled `ORDER_CANCEL` reason, seeded `ORD_CUSTOMER`, `ORD_SUPPLY`; needed when lines are cancelled); `transferOrderId`: `NOTHING_TO_TRANSFER`, `SAME_ORDER`, `NOT_FOUND`, `CUSTOMER_ORDER_NOT_OPEN`, `ORDER_OTHER_CUSTOMER`, `DEPOSIT_EXCEEDS_BALANCE` (param `balance`; it and `NOTHING_TO_TRANSFER` at completion since 9f2).
- **What it gives back**: the deposits held less the open lines left (taxes in), at least zero. The cart shows `changeOrderId`, `changeReasonCode`, `cancelledTotal` (the lines cancelled), and either `depositRefund` (then `total` is minus it) or `transferOrderId` and `transferAmount` (`total` zero). Voiding the cart releases its lines.
- **Paying**: the refund in any tender but on account (`422 NOT_ON_ACCOUNT`); beyond what each tender paid into the order's deposits, `pos.refund.otherTender` or an approval.
- **Completing**: `pos.customerOrder.cancel`, else `403 PERMISSION_DENIED` without an `approval` (`changeApprovedByEmployeeId`). `409`: `BALANCE_DUE`, `CUSTOMER_ORDER_NOT_OPEN`, `ORDER_CHANGED` (choose again). The sales order lines are cancelled (a sales order with nothing left is `CLOSED`), the ledger gets a `DEPOSIT_RETURN` (and, for a transfer, a `DEPOSIT` on the other order), a refund a GL entry (`journalEntryId`, the deposits account against the tenders) and a register entry. The order's lines get `cancelledOn`, `cancelReasonCode`; the order `cancelledTotal`, `depositRefunded` and its status (`CANCELLED` once no line was fulfilled and none is open).
- **Posted orders**: an order `FULFILLED` or `CANCELLED` holding no deposit leaves `/pos/customer-orders` for `GET /pos/posted-customer-orders/{id}` (same id; `completedAt`, `completedBy`) and its lines `/pos/posted-customer-order-lines`. A pickup or change of it is `422 orderId NOT_FOUND`; its receipts still print.
- **Ledger**: `DEPOSIT_RETURN` entries, like `DEPOSIT`, are not in the customer's balance, ageing or statements.
- **X and Z reports**: change carts are not sales; `sales.depositRefunds` `{transactions, total}`.
- **The printout**: titled "ORDER CHANGE", the lines cancelled, "Cancelled", "Deposit refunded" or "To order {orderNo}". Post-void is `409 ORDER_RECEIPT`.

**Editing an open order** (step 9f2, since 2026-12-23, V44). The same change cart adds lines to the order and replaces some of its lines; nothing of the order changes until it completes.

- **Choosing**: `POST /pos/carts/{id}/order-change {version, orderId, lineIds, cancelOrder, reasonCode, replaceLineIds, transferOrderId}`. `replaceLineIds`: lines held and copied into the cart (`lines[i].replacesOrderLineId`), at their price, discounts and source as taken; `422 replaceLineIds[i]` as for `lineIds[i]` (a line in both lists is `NOT_A_LINE_OF_THE_ORDER`), `replaceLineIds NOT_APPLICABLE` with `cancelOrder`, `409 CUSTOMER_ORDER_NOT_OPEN` on an order not open. `{orderId}` alone is accepted (add lines only). The route may be sent again with other lists: the copies follow. `409 CHANGE_ALONE` when the cart has lines of its own and would stop being this order's change. `reasonCode` is needed only with `lineIds` or `cancelOrder`.
- **Editing**: scan or `PATCH` lines as in any cart (sale lines only; the cart's own discount is `NOT_APPLICABLE`). A copy keeps its `productId`, `unitOfMeasureId` and `quantity` (`422 lines[i].<field> REPLACEMENT_FIXED`: cancel it and add another); its `unitPrice` (with `priceOverrideReasonCode`, the usual limits) and `locationId` (a sellable location of the order's store's site) may change. `replacesOrderLineId` outside a change: `NOT_APPLICABLE`; a line not held by the cart: `NOT_A_LINE_OF_THE_CHANGE`.
- **The total**: `changeOpenTotal` (the order's open lines not held) + the cart's lines − `changeDepositsHeld`. Above zero: a payment is a deposit (optional; not on account). Below zero: `depositRefund` or `transferAmount`, as before.
- **Completing**: `409`: `REASON_REQUIRED`, `NOTHING_TO_CHANGE`, `ORDER_CHANGED`, `CUSTOMER_ORDER_NOT_OPEN`, `DEPOSIT_BELOW_MINIMUM` (when the edit raises the order's total and its deposits fall below the store's `minimumDepositPercent` of it; params `minimum` (to take now) and `deposit`; else `pos.customerOrder.depositOverride` or an `approval`); `422 transferOrderId` `NOTHING_TO_TRANSFER`, `DEPOSIT_EXCEEDS_BALANCE`. `pos.customerOrder.cancel` is needed only for lines cancelled outright or deposits given back; one `approval` covers both permissions. The cart's lines join the order after its last line (`addedTransactionId`; a replaced line gets `replacedByLineId`, `cancelledOn`, no `cancelReasonCode`) and the open sales order at their source (else a new one); the order's `total` rises. A deposit: `depositAmount`, `depositApprovedByEmployeeId`, a GL entry and a register entry as for an order's cart.
- **The printout**: the lines added, then under "Cancelled" the order's lines cancelled; "Deposits to date" when a deposit was taken.

## 13z. What a till reads: its setup, customers and stock

Everything a till needs to work, with a POS session's token, its workstation's `X-Device-Key` and `pos.sale.make` alone (docs/ARCHITECTURE.md §33.15 step 9g): the store account needs no back-office role.

### `GET /pos/till-setup`

```json
{
  "store": { "id": 1, "code": "MTL", "name": "Montreal", "siteId": 10, "walkInCustomerId": 3 },
  "currency": { "id": 1, "code": "CAD" },
  "settings": { "returnDays": 30, "priceAdjustmentDays": 14, "chequeLimit": "500.00", "minimumDepositPercent": "25.00", "orderChangesAnyStore": true, "cardTerminal": "NONE" },
  "tenderTypes": [ { "id": 1, "code": "CASH", "name": "Comptant", "kind": "CASH", "isCounted": true, "givesChange": true, "mayRefund": true, "sortOrder": 10 } ],
  "reasonCodes": [ { "code": "DAMAGED", "name": "Damaged", "kind": "DISCOUNT" } ],
  "salesStaff": [ { "id": 7, "employeeNo": "E007", "name": "Marie Roy" } ],
  "taxExemptions": [ { "code": "FIRST_NATIONS", "name": "First Nations status card", "numberRequired": true } ],
  "sellableLocations": [ { "id": 4, "code": "YARD", "name": "Yard" } ]
}
```

- **Read it at each sign-in**, sending back the last answer's `ETag` as `If-None-Match`: `304` without a body when nothing changed.
- Only what is enabled: `tenderTypes` in their buttons' order (every kind; `GIFT_CARD` and `STORE_CREDIT` are still refused, `TENDER_NOT_SUPPORTED`, §13m), `reasonCodes` by kind then code, `salesStaff` who may work at the store, by name (`salesStaffId`), `taxExemptions` by code (`taxExemptionCode`, §13t), `sellableLocations` of the store's site by code (an order line's `locationId`, §13v).
- `currency` is every cart's. `chequeLimit` null: no limit. `cardTerminal`: `NONE`, the cashier records a card's approval code and last 4 digits; `MOCK`, the server plays the terminal, charging nobody (§13m). It is the server's `pos.cardTerminal` setting, the same at every till.
- `409 NOT_A_REGISTER` on a workstation without a register, as the drawer's routes (§13k).

### `GET /pos/customers?search=&limit=`

`{"data": [{"id", "customerNo", "name", "phone", "city"}]}`: the enabled customers the text finds, at most `limit` (default 20, 1 to 50).

- It matches the start of a customer number; or each word anywhere in the name, in any order, accents and case aside; or, when it is all digits and phone punctuation (3 digits or more), those digits in the phone, however either is written ("514-555" finds "(514) 555-0142").
- The customer with exactly that number comes first, then by name.
- `422 search`: `REQUIRED`, `TOO_SHORT` (under 2 characters, `params.min`), `TOO_LONG` (over 100). Wait for a pause in the typing before asking.

### `POST /pos/availability`

`{"productIds": [12, 15]}`, at most 200: what is in stock now, for the products on the screen (§33.15 step 9i). The catalog (§13l) has no stock, which changes too fast to be kept. It writes nothing.

```json
{ "workDate": "2026-12-23", "siteId": 10,
  "data": [
    { "productId": 12, "available": "0",
      "others": [ { "siteId": 11, "code": "LAVAL", "name": "Laval", "isStore": true, "available": "3" },
                  { "siteId": 12, "code": "WH", "name": "Warehouse", "isStore": false, "available": "100" } ],
      "nextReceipt": { "date": "2026-12-25", "source": "TRANSFER", "fromSiteId": 12, "fromSiteCode": "WH" } } ] }
```

- `available` is at the store (`siteId`); `others` are the company's other enabled sites, by code. On hand in the sellable locations less what orders hold, in the product's **stock unit** (`unitCode` in the catalog), never below zero.
- `nextReceipt` is when the store can have one more, as the `eta` of §13c. Null while the store has one, or when nothing says. Only `MANUAL` is a date someone was told; `LEAD_TIME` and `TRANSFER` are how long it takes **if ordered today**: show them as a delay, not as a delivery on its way. Dated receipts come with transfer orders and purchasing.
- Products come in the order asked, each once. A service, a non-inventory product and an unknown or deleted one are left out, not refused.
- `422 productIds`: `REQUIRED`, `TOO_MANY` (`params.max`). `409 NOT_A_REGISTER` on a workstation without a register.

## 14. Optional: a second user and company, to test permissions

Create the second company as an install administrator (§12b), or with the CLI as in the README's "First startup". Its `ADMINISTRATOR` role comes from the `base` profile (roles are per company):

```bash
java -jar app/target/stempy-erp-server.jar create-company code=DEMO "description=Demo" baseCurrencyCode=CAD \
    defaultLanguage=en timeZone=America/Toronto countryCode=CA profiles=ca-tax,ca-accounts
java -jar app/target/stempy-erp-server.jar assign-role U1 DEMO ADMINISTRATOR   # DEMO's ADMINISTRATOR; U1 now has 2 companies
```

The rest goes through the API (§12), as U1 in LCS:

```http
POST /access/roles               { "code": "CATALOG_READER", "name": "Catalog reader",
                                   "permissions": ["masterdata.product.read", "masterdata.productCategory.read"] }
POST /access/users               { "userNo": "U2", "name": "Reader" }               -> note the id
POST /access/users/{id}/password { "password": "..." }
PUT  /access/members/{id}        { "roles": ["CATALOG_READER"] }                    -> U2 reads LCS

-- take product deletion away from U1 in LCS, even though ADMINISTRATOR has everything
PUT  /access/members/{U1's id}   { "overrides": { "masterdata.product.delete": "DENY" } }
```

`assign-role` runs in its own process, so a running server sees what it changes within 5 minutes (`auth.permissions.cacheTtl`); restart the server to see it at once. Changes through `/access` apply at once.

---

## 15. Things worth trying

**Authentication**
- [ ] Login with a wrong password, then an unknown user: same `401 INVALID_CREDENTIALS`, same message.
- [ ] Five wrong passwords in a row, then a sixth attempt (even with the right password): `429 LOGIN_RATE_LIMITED`.
- [ ] Login body with an extra property (`"companyId": 1`): `400`.
- [ ] Any route with `Authorization: Bearer garbage`: `401 SESSION_INVALID`. With `Basic ...`: `401 AUTH_HEADER_INVALID`.
- [ ] Logout, then reuse the token: `401`.
- [ ] `set-password U1` while logged in: every session of U1 ends.
- [ ] Log in twice as U1, then `POST /auth/me/password` with the first token: the first stays valid, the second is `401`. The old password no longer logs in.
- [ ] `POST /auth/me/password` with a wrong `currentPassword` five times: the sixth try is `429`, but `GET /auth/me` still works.

**Companies and permissions** (after §14)
- [ ] U1 with two companies: `GET /auth/me` without `X-Company-Id` uses the default; with `X-Company-Id: <DEMO id>` you see DEMO.
- [ ] `X-Company-Id: 999` → `403 COMPANY_ACCESS_DENIED`; `X-Company-Id: abc` → `400 INVALID_COMPANY_ID`.
- [ ] Data created in LCS is invisible (`404` / not listed) with `X-Company-Id: <DEMO id>`.
- [ ] U2 (reader): `QUERY` works, `POST` / `PATCH` / `DELETE` → `403 PERMISSION_DENIED` naming the permission.
- [ ] The DENY override: U1 can still create and update products in LCS, but not delete them.

**Users, roles and access** (§12)
- [ ] Create a user and set its password, but give it no company: logging in is `401 INVALID_CREDENTIALS`. `PUT /access/members/{id}` with a role, and the same login works.
- [ ] Give U2 `users.access.manage` through an override, then as U2 try `PUT /access/members/{someone}` with `{"roles": ["ADMINISTRATOR"]}` → `403 CANNOT_GRANT`.
- [ ] As U2, `POST /access/users/{U1's id}/password` → `403 CANNOT_MANAGE_USER` (U1 holds more than U2).
- [ ] As the only access manager of DEMO, `PUT /access/members/{your id}` with `{"isEnabled": false}` (`X-Company-Id: <DEMO id>`) → `409 LAST_ACCESS_MANAGER`.
- [ ] Add a permission to a role while one of its holders is logged in: their next `GET /auth/me` lists it.
- [ ] `PATCH /access/users/{id}` with `"isEnabled": false`: that user's token is `401` on its next request.

**Writes**
- [ ] Create with an empty body `{}`: one `422` listing every required field.
- [ ] Send `createdBy`, `id` or `version` in a create: `READ_ONLY`. Send `companyId` or a made-up field: `UNKNOWN_FIELD`.
- [ ] `unitAmount: "-1"` → `TOO_SMALL`; `"abc"` → `INVALID_VALUE`.
- [ ] Duplicate `productNo` → `ALREADY_EXISTS` (also for a soft-deleted product's number).
- [ ] `productCategoryId` of a category from DEMO, or a deleted one → `INVALID_REFERENCE`. `currencyId: 999` → `422` with `currencyId: INVALID_REFERENCE`.
- [ ] `POST /masterdata/customers` with `"provinceCode": "NY"` (country `CA`) → `UNKNOWN_PROVINCE`; `"postalCode": "h2x1y4"` → `INVALID_FORMAT`; with `"countryCode": "US"` both are accepted. Create two customers without `customerNo` → `CA000001`, `CA000002`; `PATCH` a `customerNo` → `422`. Delete a customer, then create another with its number → `ALREADY_EXISTS`.
- [ ] `POST /company/exchange-rates` for the base currency (`currencyId` of CAD) → `BASE_CURRENCY`; the same currency and date twice → `RATE_EXISTS`; `"rate": "0"` → `TOO_SMALL`. As DEMO, `QUERY /company/exchange-rates` doesn't show LCS's rates, and `GET /company/companies/1` is `404`.
- [ ] `PATCH /company/companies/{id}` with `"defaultLanguage": "en"`, then `GET /auth/me` as a user without a language of their own → `"language": "en"`. `"baseCurrencyCode": "USD"` → `READ_ONLY`.
- [ ] `POST /masterdata/currencies` with `"code": "ZZZ"` or `"usd"` → `INVALID_FORMAT`; `PATCH` its `code` → `422`; `DELETE` → `404`. A currency added in LCS shows in DEMO's list too.
- [ ] Two PATCHes with the same `version`: the second is `409 VERSION_CONFLICT`.
- [ ] Delete without `?version=` → `422`; with a wrong version → `409`; then `GET` → `404`.

**Scheduler**
- [ ] `POST /scheduler/preview` with `"cronExpression": "0 9 * * MON#1"`: the first Monday of each coming month. With `"0 0 30 2 *"`: `422 INVALID_CRON` ("never fires").
- [ ] Create a schedule with `"cronExpression": "*/1 * * * *"` and a job from `/scheduler/job-types`; within a minute `QUERY /scheduler/runs` where `scheduleId` equals it shows a `SUCCEEDED` run (in the SYSTEM company for an install-wide one).
- [ ] `PATCH` it with `"isEnabled": false`: `nextRunAt` becomes `null` within a few seconds, and no new runs appear.
- [ ] Run now twice quickly: the second is `409 RUN_ALREADY_QUEUED`. The run's `requestedBy` is you.
- [ ] Create an install-wide schedule of `users.purge-expired-sessions` with only `name` and `jobKey`: it takes the job's default, `CRON` `15 * * * *`.
- [ ] In a working company, an install-wide schedule's id under `/scheduler/schedules` is `404`; with `X-Company-Id: 1`, `QUERY /masterdata/customers` is `403 SYSTEM_COMPANY` and `/meta` shows only the `users` and `system.scheduling` groups (`/system/*` are plain routes, not `/meta` resources).
- [ ] Stop the server while a long job runs: its run ends `ABANDONED`, and a server still running takes the schedule over.

**Searching**
- [ ] `contains` with `"%"` or `"_"`: matched literally.
- [ ] `like` with `"w*d"`, `"wo?d"`, `"*\\*"` (a literal star): wildcards only where unescaped; `"ab\\"` is `422 INVALID_VALUE`.
- [ ] Filter on `currencyId` → `422 NOT_FILTERABLE`; sort on `productCategoryId` → `NOT_SORTABLE`.
- [ ] Sort by `category.code`, then page with `limit: 1` and growing `offset`.
