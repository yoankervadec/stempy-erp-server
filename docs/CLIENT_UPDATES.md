# Server updates for the desktop client

What changed on the server that `stempy-erp-desktop` can use, newest first. Each entry maps to a row of the
client's `docs/ROADMAP.md` "Server asks" table. The full contracts are in [API_GUIDE.md](API_GUIDE.md); the
design notes in [ARCHITECTURE.md](ARCHITECTURE.md) §23.15.

---

## 2026-12-22 (latest): tax exemptions at the till (step 8b)

POS step 8b, on top of 8a below. Full contract in API_GUIDE §13t (and §13l, §13n, §13k); design in ARCHITECTURE
§19.7 and §33.15 step 8b.

- **The cart** has `taxExemptionCode` (a picker of the enabled types, `/tax/exemption-types`),
  `taxExemptionNumber` and `taxExemptionHolder`, sent by `PATCH /pos/carts/{id}` (or in the start body). Put them
  behind a "Tax exempt" action at the till. A customer's card on file fills them by itself when the customer is
  chosen; the cart's taxes come back recalculated. Any cashier may use it: no permission, no approval.
- **Refusals** to show on their fields: `taxExemptionNumber: REQUIRED` (a status card needs its number),
  `taxExemptionHolder: REQUIRED` (a walk-in: the name on the card), `taxExemptionCode: TAX_EXEMPTION_DISABLED`,
  `UNKNOWN_TAX_EXEMPTION`, `REQUIRED` (a number or holder without a type), `NO_TAX_TO_EXEMPT` (hide the action on a
  payment on account).
- **The receipt** prints the exemption after the taxes (the print route as before); `receipt.taxExemption` is
  `{name, number, holder}`.
- **X and Z reports**: `sales.taxExempt {transactions, total}` (total before tax) is new; print it under the sales if
  the report screen lists them.

## 2026-12-22: tax exemptions in the back office (step 8a)

POS step 8a. Full contract in API_GUIDE §13g ("Tax exemptions"); design in ARCHITECTURE §19.7 and §33.15 step 8a.

- **A new resource** `/tax/exemption-types` (generic screens from `/meta`): code, name, the four taxes it takes off,
  whether a certificate number is required. The `ca-tax` profile seeds `FIRST_NATIONS` and `EXPORT`.
- **Customers** have a "Tax exemption" section: type (a picker), certificate number, expiry date.
- **Invoices and credit notes** have a "Tax exemption" section: type, number, holder. A draft fills it from the
  customer by itself and recalculates the taxes as usual; nothing to do in the client beyond showing the fields.
  Posting errors to show on their fields: `taxExemptionNumber: REQUIRED`, `taxExemptionCode: TAX_EXEMPTION_DISABLED`,
  `TAX_EXEMPTION_EXPIRED`, `CREDIT_EXEMPTION_MISMATCH`.
- **A new report** `salesTaxExemptions` (from `/meta`, generic report screen): the period's exempt documents, each
  row opening its posted invoice.

## 2026-12-22: payments on account at the till (step 7d)

POS step 7d, on top of 7c2 below. Full contract in API_GUIDE §13s (and §13l, §13k, §13n); design in ARCHITECTURE
§33.15 step 7d.

- **A "Payment on account" action** at the till: choose the customer, enter the amount, then
  `POST /pos/carts {customerId, accountPayment}`. The cart comes back with no lines and `total` = the amount; take
  the payment as for a sale (`POST /pos/carts/{id}/payments`, then `/complete`). Show the customer's balance first
  if you like (`GET /sales/reports/customer-balance?customerId=`); paying more than the balance is allowed.
- **Refusals** to show on their fields: `customerId: CUSTOMER_REQUIRED` (none, or the walk-in),
  `accountPayment: MUST_BE_POSITIVE`, `accountPayment: ACCOUNT_PAYMENT_ALONE` (a scan or a line on such a cart: hide
  the scan field while `accountPayment` is set), `tenderTypeId: NOT_ON_ACCOUNT` (hide the `ON_ACCOUNT` button on
  such a cart).
- **The receipt** prints "Payment on account", the tenders, the change and the account's new balance; it goes
  through the same print route (nothing new). `receipt.account.payment` is the amount.
- **No post-void** of a payment receipt (`409 ACCOUNT_PAYMENT_RECEIPT`): hide the post-void action when the
  receipt's cart has `accountPayment`.
- **X and Z reports**: `sales.accountPayments {transactions, total}` and `sales.onAccount {transactions, total}`
  are new; `sales.transactions` and `sales.total` no longer count payments on account. Print the two new lines
  under the sales if the report screen lists them.

## 2026-12-22: returns to the account, cheque limits (step 7c2)

POS step 7c2, on top of 7c1 below. Full contract in API_GUIDE §13s, §13m and §13j; design in ARCHITECTURE §33.15
step 7c2.

- **Refunds on account**: on a return, post-void or price adjustment of a sale paid on account, show the
  `ON_ACCOUNT` button on the refund screen too: `POST /pos/carts/{id}/payments {tenderTypeId, amount}` as any refund.
  A return cart now takes the receipt's customer by itself, so the button can show as soon as a receipt line is
  brought back.
- **The account first**: a refund on another tender while the receipt's account still holds something is
  `422 tenderTypeId: ACCOUNT_FIRST` (`params.left`: what the account still holds). Suggest the on-account amount
  first (the smaller of `left` and what is due), then the money tenders. A supervisor's approval (§13o) lets money
  go first.
- **The post-void of a sale on account** now completes: hide nothing any more (undo 7c1's advice below).
- **Cheque limits**: a new store field `chequeLimit` in the back office (generic form, nothing to code). At the
  till a cheque above it is `422 amount: CHEQUE_LIMIT_EXCEEDED` (`params.limit`): open the approval dialog and send
  the payment again with `approval` (`pos.cheque.overLimit`).
- The cart's `onAccountAmount` is below zero when given back; the receipt prints the account's new balance, with no
  due date or signature line (nothing for the app to do).

## 2026-12-22: sales on account at the till (step 7c1)

POS step 7c1. Full contract in API_GUIDE §13s (and §13j, §13m, §13n); design in ARCHITECTURE §33.15 step 7c1.

- **A new tender kind, `ON_ACCOUNT`**: a payment button like the others (the `pos` profile adds `ACCOUNT`, "Au
  compte"; an existing company adds one in the tender types, with no account). Show it only when the cart has a
  customer other than the store's walk-in; the server refuses it otherwise (`422 tenderTypeId: CUSTOMER_REQUIRED`).
  Choose the customer before taking any payment: a cart with payments can't change.
- **Paying on account**: `POST /pos/carts/{id}/payments {tenderTypeId, amount, reference}` as any non-cash tender,
  `amount` at most the `balance` (default it to the balance). `reference` is the customer's purchase order:
  an optional "PO no." field. No `bank` or `cardLast4`.
- **The credit check and its approval**: the payment can be refused with
  - `422 tenderTypeId: NO_CREDIT_ACCOUNT` (`params.customerNo`): the customer has no credit limit;
  - `422 amount: CREDIT_LIMIT_EXCEEDED` (`params.customerNo, limit, balance, amount, available`): it would take
    them over their limit. Show the figures ("available: 20.00").
  Both open the usual approval dialog (staff ID and PIN, §13o): send the same payment again with `approval`; the
  approver needs `pos.account.overLimit` (supervisors have it). A cashier who holds it is never asked.
- **Completing** can now answer `409 NO_CREDIT_ACCOUNT` or `CREDIT_LIMIT_EXCEEDED` (same params) when the
  balance moved since the payment (another till, the back office) and no approval was given: tell the cashier
  to void the on-account payment and take it again with an approval.
- **The completed cart** carries `onAccountAmount`, `accountDueDate` and `accountBalance` (the customer's balance
  just after); `paidAmount` is now the money only. A short "Charged to account: 35.99, due 2027-01-06, balance
  81.98" line on the completion screen helps.
- **The receipt** needs nothing new from the app: the server's bytes already print the due date, the balance and
  a line for the customer's signature (`receipt.account` in the model: `{amount, dueDate, balance}`; null
  otherwise). The store may print two copies, one for the customer to sign and keep at the counter: the second is
  a COPY, which needs `pos.receipt.reprint` or an approval as today.
- ~~Not yet (7c2): returning or post-voiding a sale on account.~~ Done in 7c2, above.

## 2026-12-22: receipt printing, the server writes the bytes

The first printer is here: an Epson TM-T88V on USB to the Mac. Full contract in API_GUIDE §13n and §13h; design in
ARCHITECTURE §33.14. **This replaces the printing plan of 2026-12-16 below**: the app no longer turns
`layout.elements` into ESC/POS, encodes accents or decides on the drawer. It is a pipe.

- **The print answer** (`POST /pos/carts/{id}/receipts`) now carries `escpos` (the whole job, base64) and
  `printer` (`{queue, address}`, one of them set, or null). Decode `escpos` and send the bytes as they are:
  - `printer.queue`: in the main process, `spawn('lp', ['-d', queue, '-o', 'raw'])` and write the bytes to its stdin
    (never through a shell: the queue name is data). Exit code 0 means queued; anything else, show `stderr` and
    offer to retry with the same `Idempotency-Key` (the same print, no copy).
  - `printer.address`: open a TCP socket to `host:port`, write the bytes, close it.
  - `null`: no printer on this workstation, show `layout.plain` in a monospace preview as today.
  - The drawer opens from the bytes when the server says so; the app does nothing for it.
- **A "Test printer" button** on the workstation's own screen (or in the app's settings once paired):
  `POST /devices/workstations/current/test-print` answers `{printer, columns, plain, escpos}`, sent the same way.
  The ruler on the paper must fit on one line; if it wraps, the workstation's `receiptPrinterWidth` is wrong.
- **Workstation fields**: `receiptPrinterQueue` (new, the queue's name on that Mac, never with an address) and the
  width `MM_80_512` (80 mm, 42 columns: the TM-T88V). Both come through `/meta` like the others.
- **Setting up the Mac, once** (for the setup notes, not the app): a print queue whose driver is never used.
  macOS 26 refuses to create a raw queue (`lpadmin -m raw`: "Raw queues are no longer supported on
  macOS"), so the queue takes any driver that ships with macOS; the app sends its jobs with `-o raw`, which
  skips the driver and hands the bytes to the printer as they are.
  ```
  lpinfo -v | grep -i epson            # the printer's URI, e.g. usb://EPSON/TM-T88V?serial=...
  sudo lpadmin -p EPSON_TM_T88V -E -v 'usb://EPSON/TM-T88V?serial=...' -m drv:///sample.drv/epson9.ppd
  printf '\x1b@Hello\n\n\n\n\x1dV\x41\x00' | lp -d EPSON_TM_T88V -o raw    # prints "Hello" and cuts
  ```
  If `lpinfo -v` lists no Epson, the printer is not talking on its USB port. On a TM-T88V, from the
  self-test's mode menu (hold FEED while switching it on, then hold FEED 1 s): mode 10 "Interface
  Selection" to the built-in USB (or auto), and mode 11 "USB Interface Settings" to printer class (in
  vendor class the Mac sees the device but CUPS does not list it). Then set the workstation's
  `receiptPrinterQueue` to `EPSON_TM_T88V` and its width to `MM_80_512`, and print the test page.
  Tested 2026-12-22: macOS 26.7, TM-T88V on USB with the UB-U04 interface board.

## 2026-12-19: customer statements and the ageing (step 7b2)

POS step 7b2. Full contract in API_GUIDE §13 ("Statements and the ageing"); design in ARCHITECTURE §33.15 step 7.
Both need `sales.customerLedger.read` (no new permission).

- **Two new reports** in the sales menu, generic: `salesCustomerStatement` (`/sales/reports/customer-statement`)
  and `salesAgeing` (`/sales/reports/ageing`). The report page, its csv / xlsx / pdf export and
  the drill-downs work as for any report.
  - The statement: params `customerId`, `from` (optional: the first of `to`'s month), `to` (work date). Figures
    `opening`, `closing` and the ageing at `to`; rows `lines` (date, document, due date, charges, credits, running
    balance), each opening its ledger entry.
  - The ageing: params `asOf` (work date) and an optional `customerId`; one row per customer with something open
    that day, by days past due (not yet due, 1-30, 31-60, 61-90, over 90), with totals. **As of the day**: what was
    open then, not today, so a month's end keeps its figures. A row opens the customer's statement up to `asOf`.
- **The statement as the customer gets it** (a designed PDF, not the report's table export), in the **customer's
  language** (theirs, else the company's), `?language=fr|en` to override, `?download=true` as usual:
  - `GET /sales/reports/customer-statement/pdf?customerId=&from=&to=`: one customer. A "Print statement" button
    on the report page and on the customer card.
  - `POST /sales/reports/customer-statement/pdf/bulk` `{"ids"?, "from"?, "to"?, "offset"?, "language"?}`: several in
    one PDF, each with its own pages. With `ids` (at most 30): those customers; one that doesn't exist is left out
    and named in `X-Skipped-Ids`. **Without `ids`: every customer with a balance at `to`**, 30 at a time: when more
    follow, the answer carries `X-Next-Offset`; ask again with that `offset` until it is absent. `404
    NOTHING_TO_PRINT` when there is none. A "Print all statements" action on the ageing page fits: it loops on
    the offset and saves or prints each part.
- `X-Next-Offset` is exposed by CORS.

## 2026-12-19: payments in the back office (step 7b1)

POS step 7b1. Full contract in API_GUIDE §13 ("The customer ledger", "Payments"); design in ARCHITECTURE §33.15
step 7. Statements and the ageing report come in 7b2.

- **Payments**: `/sales/payments` (resource `salesPayment`). Posted as they are created: the generic create form
  posts to `POST /sales/payments` (send an `Idempotency-Key`); there is no draft, no edit and no delete. The body may
  carry `applications` (`[{entryId, amount}]`): left out, the customer's oldest open entries are settled first; `[]`
  settles nothing. A picker of the customer's open entries (`QUERY /sales/customer-ledger`, `openAmount` not 0) with
  an amount each is the one screen to build; the rest is generic. New `422` codes on `applications[i]`:
  `ENTRY_OTHER_CUSTOMER`, `APPLIED_TWICE`, `NOTHING_TO_SETTLE`, `OVER_OPEN_AMOUNT` (`open`); on `applications`:
  `OVER_AVAILABLE` (`available`, `total`).
- **Reverse** (a bounced cheque, a mistake): record action `reverse` with `reversalDate` and `reason`, generic.
  The payment becomes `REVERSED`; what it settled is owed again.
- **Apply and unapply** on customer ledger entries: record actions `apply` (oldest first, or the same
  `applications` body) and `unapply`; and on the new read-only `/sales/customer-ledger-applications`, `unapply` one.
  FactBoxes `appliedTo` / `appliedFrom` on entries, `applications` on payments. All generic.
- **Payment methods**: `/sales/payment-methods`, a plain entity (code, name, GL account, sort order, enabled). The
  `ca-accounts` profile adds CHEQUE and TRANSFER; a new setup step "payment-methods".
- **Ledger entries**: new `entryType` `PAYMENT_REVERSAL`, new `sourceType` `SALES_PAYMENT` (Navigate works).
- **Permissions**: `sales.payment.read/post/reverse`, `sales.customerLedger.apply`, `sales.paymentMethod.*`.
  AR_CLERK posts and applies but doesn't reverse; SALES_MANAGER and CONTROLLER reverse.
- A customer with a ledger entry (a payment included) can't be deleted (`409`, as with invoices).

## 2026-12-19: customer balances, credit limits and payment terms (step 7a)

POS step 7a, the first of sales on account. Full contract in API_GUIDE §5 (customers) and §13 (setup, drafts, posting,
the customer ledger); design in ARCHITECTURE §33.15 step 7.

- **A credit limit now opens an account**: a customer with no `creditLimit` doesn't buy on account, so posting a
  back-office invoice to them is `409 NO_CREDIT_ACCOUNT`; above the limit (what they owe plus the invoice) it is
  `409 OVER_CREDIT_LIMIT`. Show the `detail`: it names the customer and the amounts. A user with
  `sales.invoice.overCreditLimit` (administrators) posts anyway. Credit notes are never refused. Say on the customer
  card that an empty limit means "no account", not "no limit".
- **Payment terms**: customers gain `paymentDays` (0 to 365, optional) and the sales setup `defaultPaymentDays`
  (30). A new invoice's `dueDate` is the invoice date plus the customer's days, else the setup's; it can still be
  changed on the draft. Both fields are in the layouts (customer "billing", setup "receivables").
- **The customer's balance**: a new FactBox on customers and invoices (`customerBalance`, report
  `salesCustomerBalance`): balance, credit limit, available credit, overdue, oldest due date, open entries, payment
  terms. Needs `sales.customerLedger.read`. Nothing to build if FactBoxes are generic.
- **Customer ledger entries** gain `dueDate` (a list column).

## 2026-12-19: journals, price changes and shelf labels in a product's units (step 6c)

POS step 6c, the last of step 6. Full contract in API_GUIDE §13b (inventory journals) and §13d (prices); design in
ARCHITECTURE §33.17 and §33.15 step 6c.

- **Inventory journal lines name a unit**: `unitOfMeasureId`, any unit the product is counted in (the stock unit or
  one of its `units`, sellable or not); left out, the stock unit, as before. Read-only `unitQuantity` and
  `stockQuantity` give its ratio. Offer the product's units as the choices; new refusals on
  `lines[i].unitOfMeasureId`: `NOT_A_PRODUCT_UNIT`, `UNIT_DISABLED` (`code`).
- **`quantity` and `unitCost` are in the line's unit**: 2 BDL at 400.00 is 400.00 a bundle; posting moves 416
  pieces. Journals keep 4 decimals in any unit (no `TOO_MANY_DECIMALS` here). A quantity that is less than 0.0001 of
  the stock unit once converted is `lines[i].quantity: ZERO`. The `NEGATIVE_STOCK` / `INSUFFICIENT_STOCK` warnings'
  `onHand` is in the stock unit.
- **Prices say their unit**: price change lines and the price history (`QUERY /pricing/prices`) gain read-only
  `priceUnitId`, the product's price unit. Show it beside `newPrice`, `currentPrice` and `unitPrice` ("0.85 / FBM").
- **Margins on price changes** are now against the cost per the price unit. `unitCost` on the line is unchanged (per
  the stock unit); for a product priced in another unit it no longer compares directly with the prices, so label it
  per its unit if you show both. `BELOW_COST` gains `params.code` (the price unit) and its `unitCost` is per that unit.
- **Shelf labels** print the sales unit's price; when the price unit differs, both with their unit ("4,80 $ / UN",
  then "0,90 $ / FBM" in small type). Nothing to change in the client.

## 2026-12-18: sales lines in a product's units (step 6b)

POS step 6b. Full contract in API_GUIDE §13l (cart, scans, catalog), §13q (returns without a receipt) and §13
(invoices); design in ARCHITECTURE §33.17 and §33.15 step 6b.

- **A cart line is in a unit of its product**: a scan's line is in the barcode's unit, else the product's sales unit;
  a scan adds only to a line in the same unit. `PATCH` may name `unitOfMeasureId` on a new line, or change a sale
  line's unit (`{id, unitOfMeasureId}`): the line is priced again in the new unit, its price override dropped unless
  the same `PATCH` sends `unitPrice`. Offer the catalog's `units` of the product as the choices.
- **Prices**: `priceUnitPrice` is per the product's price unit, `listPrice` and `unitPrice` per the line's unit
  (rounded to the cent once). `unitQuantity` / `stockQuantity` give the ratio ("16 FBM = 3 UN") if you show it.
- **Decimals**: a quantity has at most its unit's `decimals`. Refused scans: `scans[i].quantity: TOO_MANY_DECIMALS`
  with `params: {scale, code}` (it was always 4), and two new codes on `scans[i].code`: `NOT_SELLABLE`,
  `UNIT_DISABLED`. A `PATCH` or the returns route: `lines[i].quantity: TOO_MANY_DECIMALS`. The base profile's `UN`
  is whole now: a till that let a cashier type 1.5 pieces gets a refusal; check `decimals` before sending.
- **New refusals on `lines[i].unitOfMeasureId`**: `NOT_A_PRODUCT_UNIT`, `NOT_SELLABLE`, `UNIT_DISABLED` (`code`),
  and `UNIT_AS_SOLD`: a return or price adjustment of a receipt line stays in the unit it was sold in.
- **The register catalog**: products gain `salesUnitId` and `units` (`{unitOfMeasureId, code, decimals,
  unitQuantity, stockQuantity, isEnabled}`, the stock unit first; only the units it sells in); barcodes gain
  `unitOfMeasureId` (null: the sales unit). Show a scanned line in its unit at once from these.
- **The receipt** prints the quantity and unit of a line in another unit than the stock unit even for one
  ("1 BDL x 942,93").
- **Back-office invoices and credit notes**: a product line takes the sales unit when it names none, may name any
  sellable unit (same refusals), and is priced through the price unit; a line crediting an invoice line keeps that
  line's unit (`UNIT_AS_SOLD`).

## 2026-12-18: units with conversions, master data (step 6a)

Not a roadmap ask: the master data units are counted in, for every module (ARCHITECTURE §33.17, §33.15 step 6a;
API_GUIDE §5). Lines don't use it yet: the POS and back-office sales lines take it at 6b, inventory journals and price
changes at 6c, so nothing changes on a cart or an invoice today.

- **Units of measure** gain `decimals` (0 to 4, default 0): how many decimals a quantity in the unit may have.
- **Products are documents now**: same routes and bodies as before, plus `GET /masterdata/products/new`,
  `POST .../calculate`, and a `units` collection read and written with the product (`/meta` declares it editable,
  like an employee's stores). A line is a unit and its ratio to the stock unit: `unitOfMeasureId`, `unitQuantity`,
  `stockQuantity` ("16 FBM = 3 UN"), `isSellable`, `isPurchasable`. Errors on `units[i].unitOfMeasureId`:
  `STOCK_UNIT`, `DUPLICATE_UNIT`; on `units`: `UNIT_IN_USE` (with `barcode`). An update event's `fields` now lists
  only what really changed.
- **Two new product fields**, in a new "Units" section with the stock unit (`unitOfMeasureId`, now labelled "Stock
  unit"): `salesUnitId` and `priceUnitId` (in "Pricing"), each the stock unit when left out, refused with
  `NOT_A_PRODUCT_UNIT` or `NOT_SELLABLE`. `priceUnitId` is chosen on create and then always in `_meta.locked`;
  `unitOfMeasureId` joins `type` there once the product has moved stock. A new product priced per board foot needs
  its FBM line in the same `POST`, which the document form already does.
- **Barcodes** gain `unitOfMeasureId` (null: the sales unit), in the product's barcodes collection too; `quantity` is
  now "Quantity per scan" of that unit. `GET /masterdata/products/lookup` answers `unitOfMeasureId` (the barcode's,
  else the sales unit).

## 2026-12-17: price adjustments and past prices

POS step 5c. Full contract in API_GUIDE §13r (and §13n, §13o, §13p), design in ARCHITECTURE §33.10 and §33.15 step
5c.

- **Price adjustment**: from the receipt search (§13p), `POST /pos/carts/{id}/price-adjustments {lines: [{lineId}]}`
  adds a `PRICE_ADJUSTMENT` line per receipt line. The server sets its quantity (the units still held), unit price
  (the drop per unit) and amounts below zero; show them read-only and send no `quantity`. It needs
  `pos.price.adjust` or an approval. Show the refusals on `lines[i].returnOfLineId`: `NO_PRICE_DROP` (with `paid` and
  `price`), `NOTHING_HELD`, `ALREADY_ADJUSTED`, `NOT_PRICED`, and `PRICE_ADJUSTMENT_EXPIRED` (with `receiptNo` and
  `days`), which no approval lifts: don't offer one. Refund it like a return.
- **Past price**: a "Price of a past date" action on a sale line sends `priceDate` (a day before today) and
  `priceDateReasonCode` (a reason of the new kind `PAST_PRICE`) in a `PATCH`. It needs `pos.price.historical` or an
  approval. Errors: `DATE_IN_FUTURE`, `REQUIRED`, `UNKNOWN_REASON_CODE`, `NOT_APPLICABLE` (a reason with no date),
  and `APPROVAL_REQUIRED` with `what: BELOW_COST`. To go back to today's price, send `priceDate: null` (or today).
  New line fields: `priceDate`, `priceDateReasonCode`, `priceDateApprovedByEmployeeId`. A scan won't add to a
  dated line.
- **Receipt**: lines gain `isPriceAdjustment` and `priceDate`; `layout` already prints "Price adjustment -
  receipt ..." and "Price of ...".
- **X and Z reports**: `sales.priceAdjustments {transactions, total}`.
- Back office: invoice lines (draft and posted) gain read-only `priceDate` and `priceDateReasonCode`; credit note
  lines from the till may be `creditKind: PRICE`.

## 2026-12-17: exchanges, post-voids and returns without a receipt

POS step 5b. Full contract in API_GUIDE §13q (and §13k, §13n, §13o, §13p), design in ARCHITECTURE §33.10 and §33.15
step 5b.

- **Exchanges**: a cart may now hold sale lines and return lines together (`MIXED_CART` is gone). Show the total
  either way: pay when above zero, refund when below, complete straight away when it is zero. The cart's discount
  comes off the sale lines only. `invoiceId` is null when nothing was sold, `journalEntryId` null when no tender
  moved.
- **One approval per save**: a save asking for a return permission and a discount at once needs one approver for
  both; `APPROVER_LIMIT_EXCEEDED` when the approver may approve the return but not the discount.
- **Return without a receipt**: on the returns route send `{code}` (scan it) or `{productId}` instead of `{lineId}`,
  exactly one (`lines[i]: ONE_OF`, `UNKNOWN_CODE`, `NOT_FOUND`). It needs `pos.return.noReceipt` or an approval. The
  server prices it at the lowest price of the store's window; show the line's `unitPrice` read-only. The store gains
  `noReceiptPriceDays` (default 90) for the store screen.
- **Post-void**: from the journal or the receipt search, `POST /pos/receipts/{id}/post-void {reasonCode}` (a `VOID`
  reason code; `pos.transaction.postVoid` or an approval). It answers `201` with a cart of every line given back, to
  refund on the receipt's tenders only, for what each kept (`NOT_AN_ORIGINAL_TENDER`, `REFUND_EXCEEDS_TENDER` with
  `left`). Show `409 OTHER_REGISTER`, `SESSION_CLOSED` (offer a return instead), `NOT_A_SALE`, `ALREADY_RETURNED`.
  The cart can't change (`409 POST_VOID_LOCKED`): hide editing, keep Void. New fields on the cart: `postVoidOfId`,
  `postVoidReasonCode`, `postVoidApprovedByEmployeeId`.
- **Receipt**: lines gain `isReturn`, the receipt `postVoidOf`; `layout` already prints "POST-VOID" and
  "Return - no receipt".
- **X and Z reports**: `sales.returns {transactions, total}` and `sales.postVoids {transactions, total}`.
- Back office: `GET /sales/posted-invoices/{id}/creditable-lines` lists what each line of a posted invoice may still be
  credited; use it to pick `creditedLineId` on a credit note line.

## 2026-12-17: returns with a receipt, and refunds

POS step 5a. Full contract in API_GUIDE §13p (and §13e for credit notes), design in ARCHITECTURE §33.10 and §33.15
step 5a.

- **A Return button**: search receipts with `GET /pos/receipts?receiptNo=` (or `customerId`, `date`, `total`), open
  one with `GET /pos/receipts/{id}`, show each line's `remaining` and `refundable`, and warn when `late` is true.
- **Bring lines back**: `POST /pos/carts/{id}/returns {lines: [{lineId, quantity, locationId}], version}`. On
  `403 PERMISSION_DENIED` open the approval dialog (as for a void) and send again with `approval`. Show return lines
  (`lineKind: RETURN`) with their amounts below zero, and offer a "defective" location picker for `locationId`.
- **Refund instead of pay** when the cart's total is below zero: the same payment dialog, the amount entered as
  given back (positive). Offer the original receipt's tenders first; another tender may answer `403` and need an
  approval. Refusals: `REFUND_EXCEEDS_DUE`, `TENDER_NOT_REFUNDABLE`.
- **The receipt** prints "Return - receipt ..." under each return line; `layout` already has it.
- A cart is sales or returns, not both, until exchanges (`MIXED_CART`).
- Back office: credit note lines gain `creditKind` (`RETURN` or `PRICE`); a `RETURN` line's price is computed, so
  make `unitPrice` read-only on it. The warning on the quantity is now `CREDIT_EXCEEDS_SOLD`. The store's
  `maxCashRefund` is gone.

## 2026-12-16: approvals at the till, discounts and price overrides

POS step 4f. Full contract in API_GUIDE §13o (and §13f, §13i, §13k, §13l, §13n), design in ARCHITECTURE §33.15 step
4f. No new route: an approval is sent again with the refused request.

- **The approval dialog**: on `403 PERMISSION_DENIED` for a void, a reprint, a paid out or a no sale, and on `422`
  with `APPROVAL_REQUIRED` from a cart change, ask for a supervisor's employee number and PIN, then send the same
  request with `"approval": {"employeeNo": "...", "pin": "..."}`.
  `approval: INVALID_APPROVAL` is a wrong number or PIN (say no more); `approval: APPROVER_LIMIT_EXCEEDED` means that
  supervisor's own limits don't cover it. Wipe the PIN from memory after sending.
- **Limits up front**: the sign-in and `GET /pos/session` answer `employee.limits`; use them to open the dialog
  before sending, and to show `params.limit` when refused (`params.what`: `LINE_DISCOUNT`, `DOCUMENT_DISCOUNT`,
  `PRICE_OVERRIDE`, `BELOW_COST`; never a cost figure).
- **Discount and price buttons on the cart**: a line's `discountPercent` or `discountAmount` with a
  `discountReasonCode`, the cart's the same, and a line's `unitPrice` with a `priceOverrideReasonCode` (reason codes
  by kind from `/pricing/reason-codes`). Show `orderDiscountAmount`, `lineDiscountTotal` and `orderDiscountTotal`.
  An override stays through rescans and resume; clear its reason to go back to the list price.
- **The receipt and the journal**: lines carry `discount` and `discountPercent`, the receipt `discount` before the
  subtotal; `layout` already prints them. Journal rows gain `voidApprovedBy`, `discountTotal`, `discountsApproved`;
  prints and drawer movements name their approver (`approvedByEmployeeId`, `approvedBy`).
- Back office, generic screens from `/meta`: the POS role's `limits` section; the cart's `discount` section and the
  approvers in the transaction and movement screens.

## 2026-12-16: receipts and the electronic journal

POS step 4e, server side. Full contract in API_GUIDE §13n, design in ARCHITECTURE §33.14 and §33.15 step 4e. The
printing itself is the client's Phase 4 work, waiting for the real printer:

- **After `complete`**, ask for the original: `POST /pos/carts/{id}/receipts` with an `Idempotency-Key`. Until the
  printer is here, show `layout.plain` in a monospace preview (it is what the paper will show, in the printer's
  columns).
- **Printing, once the printer is here** (replaced on 2026-12-22: the server now sends the bytes, see above): send `layout.elements` in order as ESC/POS over TCP to
  `receiptPrinterAddress`: `text` lines as they are (bold when `bold`, double width and height when `large`), the
  `barcode` element as CODE128, then cut and, for cash, kick the drawer. The server already aligned every line to the
  printer's width (`receiptPrinterWidth`); only encode the accents for the printer's code page.
- **Reprint** and **gift receipt** buttons on the completed cart and in the journal (`{"gift": true}`). A reprint by a
  cashier is `403 PERMISSION_DENIED` (`pos.receipt.reprint`): offer a supervisor's sign-in until 4f's approvals.
- **The electronic journal** at the till (`GET /pos/journal`, `pos.report.read`): a list of the store's completed and
  voided transactions with filters (register, session, employee, status, dates, receipt number) and paging by
  `cursor`; open a row's receipt with the print route.
- Back office, generic screens from `/meta`: `posReceiptPrint` at `/pos/receipt-prints` (read-only), the
  `receiptPrints` of a `posTransaction`, and a "Receipt" preview on a completed transaction
  (`GET /pos/transactions/{id}/receipt`, show `layout.plain`).

## 2026-12-15: pay and complete at the till

POS step 4d. Full contract in API_GUIDE §13m (and §13, "The customer ledger"), design in ARCHITECTURE §33.15 step 4d.
Custom screens at the till, with the POS session's token and the `X-Device-Key`:

- **A pay screen** from the cart: the total, then each payment as it is taken
  (`POST /pos/carts/{id}/payments`, with an `Idempotency-Key`). Show `checkout` from every cart answer: `balance`,
  `cashDue` (what to ask for in cash, rounded to the nickel), and once `settled`, `change` to hand back.
  - Cash: amounts in whole nickels; quick buttons for `cashDue` and the next bills up help.
  - Card (standalone terminal): the cashier types the amount on the terminal, then enters the approval code
    (`reference`) and the card's last 4 digits (`cardLast4`), both required.
  - Cheque: its number (`reference`) and `bank`, both required.
  - Errors come per field (`NOT_WHOLE_NICKELS`, `CHANGE_NOT_ALLOWED`, `REQUIRED`, `NOT_APPLICABLE`): show them on the
    field. Gift cards and store credit are refused for now (`TENDER_NOT_SUPPORTED`): hide those tender types.
- **Void a payment** from the list (`POST .../payments/{paymentId}/void`); a card one is voided on the terminal too.
  While a cart has approved payments, changing, suspending or voiding it is `409 CART_HAS_PAYMENTS`: lock the cart
  screen on the pay screen, or offer to void the payments.
- **Complete** once `settled` (`POST .../complete` with the cart's `version` and an `Idempotency-Key`; retry with the
  same key after a timeout). Show `change` and `receiptNo`, open the drawer for cash, then start the next cart. The
  receipt itself comes at 4e. `409 BALANCE_DUE` means a payment is missing; `CART_TOTAL_CHANGED` asks to change the
  cart so it is priced again; `POS_SETUP_INCOMPLETE` names the missing accounts for a supervisor.
- **The drawer**: X and Z reports now expect the cash and card takings, and carry `sales` (`transactions`, `total`,
  `changeGiven`, `cashRounding`): show them on the reports.
- Back office, generic screens from `/meta`: `posPayment` at `/pos/payments` (read-only), the completion and payment
  sections of `posTransaction`, and `customerLedgerEntry` at `/sales/customer-ledger` (`sales.customerLedger.read`).
  Open a register entry's `CUSTOMER_LEDGER_ENTRY` links on `customerLedgerEntry` (back-office postings have one too
  now). A `pos.transaction` GL entry opens its `posTransaction` from Navigate (the server's drill-down).

## 2026-12-15: posted invoices and the sales register

POS step 3b. Full contract in API_GUIDE §13 ("Posted invoices", "The sales register"), design in ARCHITECTURE §28.12
and §33.15 step 3b. Generic screens from `/meta`:

- **A new resource `postedSalesInvoice`** at `/sales/posted-invoices`: posted invoices and credit notes, read-only
  (list, card with its lines, history, PDF, the `reassignSalesStaff` action). Add it to the menu beside the drafts.
- **`salesInvoice` holds drafts only.** Posting answers the posted invoice: open it at `/sales/posted-invoices/{id}`
  (same id) and close the draft's card, which is now `404`. A posted invoice opened from a list, a FactBox, a cue or
  a drill-down now names `postedSalesInvoice`.
- Drafts lost the posting fields (`invoiceNo`, `creditedTotal`, `exchangeRate`, `baseSubtotal`, `baseTotal`,
  `billTo*`, `postedAt`, `postedBy`, `staffId`, `journalEntryId`; on lines `inventoryEntryId`, `costAmount`): drop
  them from any custom draft view; they are on the posted resource.
- **Reassigning sales staff** moved to `POST /sales/posted-invoices/{id}/reassign-sales-staff`; `NOT_POSTED` is gone.
- A credit note naming an invoice that isn't posted is refused on save (`creditedInvoiceId: INVOICE_NOT_CREDITABLE`):
  pick the credited invoice from `postedSalesInvoice`.
- **A new resource `salesRegisterEntry`** at `/sales/register` (`sales.register.read`): one entry per posting with its
  amounts in the base currency (a credit note's negative) and `links` to the invoice and its GL entry. A generic
  read-only list and card; each link opens its document (`INVOICE` and `CREDIT_NOTE` on `postedSalesInvoice`,
  `GL_ENTRY` on `glJournalEntry`).

## 2026-12-15: the cart at the till

POS step 4c. Full contract in API_GUIDE §13l, design in ARCHITECTURE §33.15 step 4c and §33.17. Custom screens at the
till, with the POS session's token and the `X-Device-Key`; no payment yet (4d):

- **The register catalog**: `GET /pos/catalog` at sign-in, then with the last `cursor` from time to time, paging while
  `complete` is false. Keep products and barcodes by `id` (the last copy wins), drop disabled and deleted ones. A scan
  shows its line at once from this cache; the price comes from the cart's answer.
- **The cart**: start one (`POST /pos/carts`) or pick up `GET /pos/carts/current`. Send scans in bursts
  (`POST /pos/carts/{id}/scans`): the scans made while a write is in flight go together in the next one, each call with
  an `Idempotency-Key`. Show `rejected` scans marked on screen; show `warnings` (`NOT_AVAILABLE`) without blocking.
- **Changes** (quantity, a line by product search, removing a line, customer, sales staff, note) as a `PATCH` of the
  cart with its `version`; on `409 VERSION_CONFLICT` take `current`.
- **Suspend**, a **suspended carts** list for the store, **resume** on any register, **void** (with a `VOID` reason
  code when the cart has lines, and `pos.transaction.void`: hide or ask a supervisor otherwise).
- Closing the drawer with a cart that has lines answers `409 OPEN_CART`: offer suspend or void first.
- Back office: `posTransaction` at `/pos/transactions` and `posTransactionLine` at `/pos/transaction-lines`, generic
  read-only screens (`posAdmin.transaction.read`).

## 2026-12-14: the drawer at the till

POS step 4b. Full contract in API_GUIDE §13k, design in ARCHITECTURE §33.15 step 4b. Custom screens at the till, with
the POS session's token and the `X-Device-Key`:

- **Drawer state** (`GET /pos/drawer`) after sign-in: no `session` means "Open the drawer", with `lastClosingFloat` as
  the float to count (a denomination grid summing to the amount helps; the server takes either).
- **Open**, then **drop**, **paid in**, **paid out** and **no sale** buttons, each sending an `Idempotency-Key` so a
  retry after a timeout records one movement. Paid outs and no sales pick a reason code (`PAID_OUT`, `NO_SALE`); paid
  ins and outs an account. Print the movement as a slip (receipts come at 4e).
- **X report** any time; **close** as a blind count: one count per counted tender type, then the closing float; show
  the Z report it answers, and `last-report` to print it again.
- A warning `CASH_DRAWER_NOT_WIRED` on open: the workstation has no drawer wired, open it by hand.
- Back office: `posSession` at `/pos/sessions` and `posCashMovement` at `/pos/cash-movements` (generic read-only
  screens, `posAdmin.session.read`), with a "Report" action calling `GET /pos/sessions/{id}/report`.

## 2026-12-14: POS setup screens

POS step 4a. Full contract in API_GUIDE §13j, design in ARCHITECTURE §33.15 step 4a. Four new resources, all generic
entity screens with their layouts in `/meta`, nothing custom:

- **`posSetup`** at `/pos/setup`: one record per company (open the existing one, like the sales setup).
- **`tenderType`** at `/pos/tender-types`: list sorted by `sortOrder`; `kind` is fixed after create.
- **`posStore`** at `/pos/stores` and **`posRegister`** at `/pos/registers`. A register's `workstationId` would be
  easier as a lookup filtered to the store's site; today the server answers `WORKSTATION_OF_ANOTHER_STORE`.
- Permissions are `posAdmin.*` (user roles), not `pos.*` (POS roles): a navigation group "POS setup" in the back
  office.
- The `pos` setup profile now appears in the create-company and apply-profiles screens (it pulls in `ca-accounts`).

## 2026-12-14: sales invoices move stock

Inventory step 6. Full contract in API_GUIDE §13 (Drafts, Posting, Credit notes), design in ARCHITECTURE §30.11 step 6.
Nothing to change for the client to keep working: every new field is in `/meta` and the layouts already. What to
check on the invoice screen:

- **`locationId`** on the invoice header (section `general`): where its stock leaves from, a credit note's where it
  comes back to. A new invoice gets the sales setup's new **`defaultLocationId`** (setup section `stock`); a new credit
  note of an invoice gets the invoice's. Warning `locationId: LOCATION_REQUIRED` while an inventory line has none.
- **Credit note lines**: `creditedLineId` (a lookup among the credited invoice's lines would help: today it is a plain
  id field) and `returnToStock` (checkbox, default checked; unchecked credits money only). Naming `creditedLineId`
  fills the product, description, unit, tax category and price on `calculate`. Warning `RETURN_EXCEEDS_SOLD` on the
  quantity.
- **Posted lines** show `costAmount` (only with `masterdata.product.field.cost.read`) and `inventoryEntryId`.
- New refusals when posting: `422` on `locationId` and `lines[i].quantity`, `409 INVENTORY_SETUP_INCOMPLETE`,
  `409 INSUFFICIENT_STOCK`, `409 NO_COST`; shown like the other posting refusals.

## 2026-12-12: POS sign-in, restoring a POS session

Follow-ups to B2 below. Full contract in API_GUIDE §13i, design in ARCHITECTURE §37.6.

- **`GET /pos/session`** (new), with a kept POS token and its `X-Device-Key`: who is signed in and where, the sign-in's
  answer without the token (`{expiresAt, idleTimeoutSeconds, employee{..., posRole{...}}, workstation{id, code},
  store{id, code, name}, companyId}`). Use it when the till restarts with a kept POS token, to show the cashier
  without asking for the PIN again. With an account token: `404 NO_POS_SESSION`.
- **An ended POS session stays ended.** When the employee may no longer sign in there, the session is ended, not only
  refused: re-enabling the employee doesn't bring the old token back. Also ended now: when the workstation is
  disabled (was `403 DEVICE_NOT_PAIRED`, now `401 SESSION_INVALID`), when the account's access to the company is
  disabled (was `403 COMPANY_ACCESS_DENIED`, now `401 SESSION_INVALID`), and when the workstation is paired again or
  unpaired. In every case: back to the staff ID and PIN prompt.
- A wrong `X-Device-Key` is still `403 DEVICE_NOT_PAIRED`, and leaves the session as it was.

## 2026-12-12: POS sign-in

The last part (B2) of the "PIN sign-in" redesign, and what **replaces the roadmap ask "PIN sign-in"**: that ask had a
user's PIN open a full user session; instead, an employee's staff ID and PIN open a POS session under the store
account's session. Full contract in API_GUIDE §13i (and §4 for the auth routes), design in ARCHITECTURE §37.6. In
the desktop's `docs/ROADMAP.md`, the ask leaves the "Server asks" table, and item 4's "cashiers switch by PIN" becomes
"employees sign in to the POS with their staff ID and PIN".

- **`POST /pos/sign-in { "employeeNo", "pin" }`**, with the store account's token, `X-Device-Key` and the company:
  answers `{token, expiresAt, idleTimeoutSeconds, employee{id, employeeNo, name, posRole{id, code, name}},
  workstation{id, code}, store{id, code, name}, companyId}` (`Cache-Control: no-store`). Refusals, in order:
  `403 POS_SESSION`, `403 COMPANY_ACCESS_DENIED`, `422`, `403 NOT_A_STORE_ACCOUNT`, `403 DEVICE_NOT_PAIRED`,
  `403 STORE_MISMATCH`, `429 LOGIN_RATE_LIMITED`, `401 INVALID_CREDENTIALS` (one message for every bad credential).
- **Keep both tokens.** Send the POS token with the same `X-Device-Key` on every POS request: without it, or from
  another computer, `403 DEVICE_NOT_PAIRED`; with another `X-Company-Id`, `403 COMPANY_ACCESS_DENIED`. It holds the
  account's permissions plus the employee's `pos.*` ones (`GET /auth/me`, `/meta`).
- **It ends** with `401 SESSION_INVALID` after 30 minutes idle (`idleTimeoutSeconds`), with the account session, and
  as soon as the employee may no longer sign in there: go back to the staff ID and PIN prompt. Using it keeps the
  account session alive.
- **"Switch cashier"**: `POST /pos/sign-out` (`204`) with either token, then sign in again; a new sign-in also
  replaces the previous one. `/auth/logout` with the account's token ends both.
- **With a POS token**, `POST /auth/me/password` is `403 POS_SESSION`, and `GET /auth/session` answers with the POS
  session's expiry and idle timeout.
- **New permission** `pos.sale.make` (POS roles only, §13f): without it, an employee can't sign in.
- `INVALID_CREDENTIALS`'s French text now fits a PIN too: "Identifiants invalides : vérifiez le numéro et le mot de
  passe, ou le NIP".

## 2026-12-12: a workstation's store, and store accounts

The third part (B1) of the "PIN sign-in" redesign (ARCHITECTURE §37). Full contract in API_GUIDE §13h, design in
ARCHITECTURE §36.6.

- **Workstations** gain `siteId` (a lookup on sites, optional): the store the computer stands in, in the card's
  `general` section and the list. A site that isn't a store is `422 siteId: NOT_A_STORE`.
- **Store accounts**: a new resource `storeAccount` at **`/devices/store-accounts`** (generic routes, permissions
  `devices.storeAccount.*`), in the `devices` menu group: `userId`, `siteId` (a store), `isEnabled`. Refusals:
  `userId: ALREADY_EXISTS` (one per user in a company), `userId: NOT_AN_ACTIVE_MEMBER` (give the account access to the
  company first), `siteId: NOT_A_STORE`.
- **The `devices` menu group moved** after inventory in `/meta`'s order. If the client orders menu groups itself,
  nothing changes.

## 2026-12-12: POS roles and employee PINs

The second part (A2) of the "PIN sign-in" redesign (ARCHITECTURE §37). Full contract in API_GUIDE
§13f and §12, design in ARCHITECTURE §37.5. Nothing signs in with a PIN yet: the POS sign-in comes in B2.

- **POS roles**: a new resource `posRole` at **`/staff/pos-roles`** (generic reads, `POST` / `PATCH` with a
  `permissions` list in the body, `GET {id}/permissions`), permissions `staff.posRole.read` / `.manage`. Fields:
  `code`, `name`, `allPermissions`, `isEnabled`. The role editor builds its list from **`GET /staff/pos-permissions`**
  and uses a custom `permissions` tab, as the user role card does. Refusals: `NOT_A_POS_PERMISSION`,
  `UNKNOWN_PERMISSION`.
- **POS permissions are kept apart** (breaking, but no POS permission is declared yet, so nothing changes today):
  a permission whose name starts with `pos.` is given only by POS roles. User roles and overrides refuse one with
  `422 NOT_A_BACK_OFFICE_PERMISSION`, an `allPermissions` user role doesn't hold it, and `GET /access/permissions`
  no longer lists it.
- **Employees** gain `posRoleId` (a lookup on POS roles) and the read-only `pinSetAt` (`null`: no PIN), in a new
  `pos` section of the card. Show "has a PIN" as `pinSetAt != null`.
- **PIN actions** in the employee's `_meta.actions` (permission `staff.employee.pin`):
  - `setPin`: `POST /staff/employees/{id}/pin { "pin": "1234" }`. Its `pin` param is `secret`: mask it. Allowed
    values are 4 to 8 digits, sent as a string (`422 pin: INVALID_PIN`).
  - `clearPin`: `POST .../clear-pin`, needs confirmation, offered only when the employee has a PIN
    (`409 NO_PIN` otherwise).
  - Both answer with the employee and add `PIN_SET` / `PIN_CLEARED` to its history.

## 2026-12-12: employees, and no more PIN approvals (breaking)

Replaces the roadmap ask "PIN sign-in" (design in ARCHITECTURE §37; this is its first part, A1).
Full contract in API_GUIDE §13e and §13f, design in ARCHITECTURE §37 and §32.7.

- **Sales staff are employees.** `/sales/sales-staff` is gone; use **`/staff/employees`** (a document, permissions
  `staff.employee.*`, new menu group `staff`): `employeeNo` (was `code`), `name`, `userId`, `homeSiteId`
  (required, a store), `commissionPlanId`, `isEnabled`, and a `stores` collection (`siteId`: other stores they may
  work at). New refusals: `NOT_A_STORE`, `DUPLICATE_STORE`, `HOME_STORE_LISTED`. `salesStaffId` on invoices, lines,
  commission entries, the reassign action and the commissions report keeps its name and now names an employee.
- **Commission plans moved** to `/staff/commission-plans` (permissions `staff.commissionPlan.*`, were
  `sales.commissionPlan.*`); same fields.
- **No approval in the back office.** Above the saver's limits a save is `422 OVER_LIMIT` (was
  `APPROVAL_REQUIRED`), same fields and params: someone whose role allows it saves the document. The `approval`
  body is gone (`422 approval: UNKNOWN_FIELD`), and so are `INVALID_APPROVAL` and `APPROVER_LIMIT_EXCEEDED`.
  Drop the PIN dialog of the discount screens.
- **Fields removed**: the invoice's `discountApprovedByUserId` and the lines' `approvedByUserId`.
- **`PUT /auth/me/pin` is removed**, with the user's PIN. Employees get a PIN (set by a manager, see the entry above),
  and the POS signs them in with their staff ID and PIN.

## 2026-12-12: workstations

Roadmap ask "Workstations" (item 3). Full contract in API_GUIDE §13h, design in ARCHITECTURE §36.

- **Resource `workstation`** at `/devices/workstations`, in `/meta` like any resource (list, card, history), in a new
  `devices` menu group; permissions `devices.workstation.*` and `devices.workstation.pair`.
- **Peripheral fields**: `receiptPrinterAddress`, `receiptPrinterWidth` (`MM_58` / `MM_80`), `cashDrawer` (`NONE` /
  `RECEIPT_PRINTER`), `customerDisplay`, `paymentTerminalAddress`, `paymentTerminalId`, `labelPrinterAddress`.
  **Read only**: `paired`, `pairedAt`, `pairedHost`, `pairedPlatform`, `clientVersion`, `lastSeenAt`.
- **`pair` action** (override): `POST .../{id}/pair { version, installId, host, platform, clientVersion }` answers
  `{ deviceKey, workstation }`; the key is shown once. `_meta.actions` has `pair` with no `params`. Its `confirm` text
  is one text for both cases ("A computer already paired to it is unpaired"), not a second one naming `pairedHost`:
  an action has one confirmation text.
- **`unpair` action** (ordinary, no body): `POST .../{id}/unpair`, offered on paired rows only; `409 NOT_PAIRED`.
- **`X-Device-Key`** header on that company's requests once paired (allowed by CORS). `GET .../current`: the paired
  row with `_meta`, or `404 DEVICE_NOT_PAIRED` (drop the key). It needs no `devices` permission.
- Error codes: `DEVICE_NOT_PAIRED` (404 here; 403 on the routes that will require a device), `NOT_PAIRED` (409),
  `INVALID_PORT` (422, on an address field), `VERSION_CONFLICT` (409, a stale `version` in the pair body).
- `lastSeenAt` is written when the server checks the key (`current` today, PIN sign-in later), at most every 5
  minutes; `clientVersion` is written at pairing only.

## 2026-12-12: session restore

Roadmap ask "Session restore" (item 4, "Stay signed in"). Full contract in API_GUIDE §4.

- **`GET /auth/session`**, signed in is enough (no `X-Company-Id`): the login answer without `token`, `{ expiresAt,
  idleTimeoutSeconds, user, companies, defaultCompanyId, language }`, in the same shapes. At launch, with a kept
  token: call it; a `401` (`SESSION_INVALID`, or `UNAUTHENTICATED` without a token) means show the sign-in form.
- `companies` is computed on each call, so a company added since the sign-in shows without signing in again.

## 2026-12-11: tax admin

Not a roadmap ask: new resources the generic screens show with no client code (ARCHITECTURE §19.6, API_GUIDE
§13g).

- **Five resources in a new `tax` menu group**: `taxJurisdiction`, `taxCategory`, `taxRate`, `taxRule` (entity
  routes) and `taxGroup` (a document with its `lines`). `/meta` gives their fields, layouts and permissions as for
  any resource; `ADMINISTRATOR` roles hold the new `tax.*` permissions.
- **Jurisdictions and categories have no delete** (`can.delete` is false, no `DELETE` route): they are disabled.
- A rate in a group, or a group a rule names, answers a delete with `409 RECORD_LOCKED`, and its `_meta.can.delete`
  is false.
- Most of a rate's fields are create-only (`writable.update` false in `/meta`): a rate change is a new rate.

## 2026-12-11: who may see what products cost

Not a roadmap ask: a server change the client must follow (ARCHITECTURE §16.3, API_GUIDE §12).

- **A new permission, `masterdata.product.field.cost.read`**, hides every cost and margin: a product's `unitCost`,
  a price change line's `unitCost` and `marginPercent`, an inventory journal line's `unitCost`. Without it they
  are missing from answers and from `/meta` (forms, columns, layouts), like any field the user may not read; sending
  one is `422 UNKNOWN_FIELD`. `ADMINISTRATOR` roles hold it; other roles need it added to keep showing costs.
- The price change `BELOW_COST` warning still comes, but without `params.unitCost` for a user who may not see it
  (its French text no longer names the cost).
- **The permission catalogue** (`GET /access/permissions`, a role's permissions) gives each permission `group` (its
  resource), `field` and `fields` (what a field permission hides): list field permissions under their resource in
  the role editor instead of in one flat list.
- A document's history masks its lines' hidden fields too (`{"masked": true}`), as a record's already did.

## 2026-12-11: permission before anything else

Not a roadmap ask: a server change the client may notice (ARCHITECTURE §16.4).

- A caller without the permission now gets `403 PERMISSION_DENIED` from the schedule routes (`PATCH`, `DELETE`,
  `run-now`, `preview`), the number series routes (`PATCH`, `DELETE`, `counters`, `set-next`) and
  `POST /sales/invoices/{id}/reassign-sales-staff`, where it got `404` for an unknown id or `422` for a missing
  `?version=` or body field. Callers who hold the permission see no change.

## 2026-12-11: four decimal types

Not a roadmap ask: a server change the client may notice (ARCHITECTURE §35.6).

- **Percentages are stored with 6 decimals**: invoice and line `discountPercent`, a price change line's
  `changePercent` and `marginPercent`, the discount limits' three percents, and the commission rates. Their values
  now read `"15.000000"` where they read `"15.00"` (or `"5.2500"` for a commission rate). Parse them as numbers,
  as for every decimal; `/meta`'s `scale` (unchanged: 2, or 4 for commission rates) is still what to show and accept.
- **`/meta` gives `format: "percent"`** for those discount, change, margin and limit fields too (the commission
  rates already had it).
- A decimal field without a declared `scale` now refuses more decimals than its column holds (`422
  TOO_MANY_DECIMALS`, `params.scale`) instead of the database rounding them. No field the client edits is
  affected today: each one already declares its scale or is a rounded amount.

## 2026-12-11: creating companies

Not a roadmap ask: a server change the client may offer (ARCHITECTURE §34.5, API_GUIDE §12b).

- **In the SYSTEM company**, an install administrator can create a company: `GET /system/setup-profiles` lists
  the setup profiles to offer (name, description in the user's language, `requires`, `alwaysApplied` for `base`);
  `POST /system/companies` takes the company's fields and the chosen `profiles`; `POST
  /system/companies/{id}/apply-profiles` adds profiles to a company in use and lists what it skipped. Permissions
  `system.company.create` and `system.company.setUp`, held in SYSTEM; in any other company these answer
  `403 SYSTEM_COMPANY_REQUIRED`.
- These are plain routes, not `/meta` resources: the "Administration" screen calls them directly. A new company
  has no members: follow with `POST /access/users/{id}/assign-role` for its first administrator.
- `403 SYSTEM_COMPANY`'s message now lists companies among what the SYSTEM company reaches.

## 2026-12-10: the SYSTEM company; one schedule resource

Not a roadmap ask: a server change the client must follow (ARCHITECTURE §16.7).

- **`/auth/login` marks the SYSTEM company**: each of `companies` has `isSystem`, true for id 1. Its members are
  install administrators. Don't offer it as a working company: show it apart (an "Administration" entry), and
  pick a working company by default. `defaultCompanyId` now prefers the user's only working company over it.
- **In the SYSTEM company a request reaches only** `/auth/*`, `/access/*`, `/scheduler/*`, `/meta` and `/home`;
  anything else answers `403 SYSTEM_COMPANY`. `/meta` there lists only the `users` and `system.scheduling`
  groups, so a client driven by `/meta` needs nothing more.
- **`systemSchedule` and `systemScheduleRun` are gone**, with `/scheduler/system-schedules`,
  `/scheduler/system-runs` and the `scheduler.system.read` / `.manage` permissions. The install-wide schedules
  are `schedule` and `scheduleRun` in the SYSTEM company, with `scheduler.schedule.*`.
- **`jobKey` lists every job type** in `/meta`; offer only those `GET /scheduler/job-types` returns (the ones the
  request's company may schedule). A run's `errorDetail` now needs `scheduler.schedule.manage`.

## 2026-12-08: lookups on resource fields; reason code pickers

Roadmap ask "Lookup on the reason code fields, filtered by kind".

- **`lookup` on resource fields and collection columns** in `/meta`, shaped exactly like a report or action
  parameter's: `{resource, field, where: [{field, value}]}` (fixed values only, so no `param` conditions here).
  Offer the same picker the client already builds for parameters: it lists `resource` narrowed by `where` and
  fills the field with the chosen record's `field`. The value stays a string and the server checks it on save.
  Sent only to callers who can read the target resource and field; without it, the field is a text box as before.
- **Sales invoices**: `discountReasonCode` (invoice and lines) picks among the enabled `DISCOUNT` reason codes,
  the lines' `priceOverrideReasonCode` among the enabled `PRICE_OVERRIDE` ones (`reasonCode` by `code`, where
  `isEnabled = true` and `kind` = the kind).

## 2026-12-08: `_meta.can.print` per record

Roadmap ask "Per-record print permission on price changes".

- **Every record's `_meta.can` has `print`**: whether this record prints now (`GET {path}/{id}/pdf`): the
  resource prints (`/meta` `can.print`), you hold its permission, and its state allows it. Always false on a
  resource that doesn't print.
- **Price changes**: false on a draft and a cancelled change, true once approved or applied (the route still
  answers `409 NOT_APPROVED_YET` otherwise). Sales invoices: true for every invoice you can read, drafts included
  (they print with their watermark).
- **Client**: offer "Print" on a record page when `_meta.can.print` is true, rather than `/meta` `can.print`
  alone. Bulk print is unchanged: records that don't print are left out and named in `X-Skipped-Ids`.

## 2026-12-08: the scheduler is resources

Second half of the roadmap ask "Scheduler and numbering as resources" (the scheduler; numbering is below). The
ask is done.

- **The `schedule` screen is gone** from `/meta`. Schedules and runs are four resources, in the menu group
  `system.scheduling`, all with the generic list (`QUERY`, filters, count, export), record page and history:
  - **`schedule`** (`/scheduler/schedules`): the company's schedules, read with `scheduler.schedule.read`;
  - **`systemSchedule`** (`/scheduler/system-schedules`): install-wide ones, read with the new
    `scheduler.system.read` (whoever held `scheduler.system.manage` has it), written and run with
    `scheduler.system.manage`;
  - **`scheduleRun`** (`/scheduler/runs`) and **`systemScheduleRun`** (`/scheduler/system-runs`): their runs,
    read only, newest first, filterable by `scheduleId`, `status`, `trigger`.
- **Create, update, delete** are the generic form and `DELETE ?version=N` on each path. The scope is the
  path's: `scope` is no longer a field (sending it is `UNKNOWN_FIELD`). `jobKey` is set on create only.
  Leave `scheduleType`, `cronExpression` and `interval` out and the server takes the job type's default
  schedule (the client no longer copies `defaultSchedule` into the form); without a default, `scheduleType`
  is `REQUIRED`.
- **Fields from `/meta`**: `jobKey` is an `enum` of the job types that scope may run, with their names (a row may
  hold a key no longer listed: show it as it is). `cronExpression` and `interval` carry
  `visibleWhen: {field: "scheduleType", values: [...]}`, a new hint on resource fields shaped like a screen
  field's: show (and send) the field only while it holds. `parameters` (and a run's `parametersOverride`) has
  the new type **`json`**: a JSON object, edited as JSON; the server checks it on save with the job type's rules
  (`422 parameters.days: INVALID_TYPE`). A `json` field filters with `isNull` only and doesn't sort.
- **The record page**: sections `general`, `timing`, `parameters`, `execution`, `state`; the `runs` collection
  (`source: {resource: "scheduleRun" | "systemScheduleRun", field: "scheduleId"}`); a custom tab **`preview`**
  (texts `nextRuns`, `at`, `local`, `none`) the client draws from `GET {path}/{id}/preview?count=` (unchanged,
  `{timeZone, times: [{at, local}]}`); then history.
- **`runNow` action** in `_meta.actions` (confirmed, its question names the schedule; one optional `json`
  parameter, `parameters`): `POST {path}/{id}/run-now`, `200` with the schedule. The queued run appears in the
  runs collection. Offered to holders of `scheduler.schedule.run` (`scheduler.system.manage` for install-wide
  schedules) when the job is on this server and they hold the job's own permission; `_meta.can.update` and
  `.delete` are false without that permission too. `409 RUN_ALREADY_QUEUED` as before.
- **Changed shapes**: a schedule no longer returns `scope`, `jobRegistered` (a `jobKey` missing from the field's
  `values` is a job this server lacks), `lastFailed` (from `lastStatus`: `FAILED`, `TIMED_OUT`, `ABANDONED`),
  nor `runningOn` computed: `runningOn` is the lease's instance and the new `runningUntil` its end (running while
  it is ahead). A run no longer returns `scope`, `isFinished`, `isFailure`; its `errorDetail` field is present
  only for holders of `scheduler.system.manage`. `requestedBy` and `scheduleId` are references (`_refs`).
- **Removed**: `GET /scheduler/schedules` (the list, and `?scope=`: use `QUERY` on each path), `GET
  /scheduler/runs` (use `QUERY`), `POST /scheduler/schedules/{id}/runs` (use `run-now`), and the screen's texts
  and value lists. Kept: `GET /scheduler/job-types`, `GET {path}/{id}/preview`, `POST /scheduler/preview`,
  `GET /scheduler/runs/{id}` (now generic, company runs; `/scheduler/system-runs/{id}` for install-wide ones).
- So **`SchedulerScreen`, its dialogs, `api/scheduler.ts` and `api/screenTypes.ts`** can go (members keep the
  only screen: check whether `screenTypes.ts` still serves it before deleting it). What stays client-side: the
  `preview` tab, and optionally a richer `parameters` editor as an override of the `json` input.

---

## 2026-12-08: number series are resources

First half of the roadmap ask "Scheduler and numbering as resources" (numbering; the scheduler follows).

- **The `numberSeries` screen is gone** from `/meta`. Number series are now the resource **`numberSeries`**
  (`/numbering/series`, menu group `system.numbering`): generic list (`QUERY`, filters, export), `GET /new`,
  record page, history, and the generic form for create and update (same paths and bodies as before). Delete
  is the generic `DELETE ?version=N`.
- **`documentType`** is an `enum` whose `values` are the document types on this server, with their names. A
  row may hold a value no longer listed (a type removed from the server): show it as it is.
- **`_meta`** is a record's: `can.delete` false once used or while the default; `locked`
  `["mode", "pattern", "startValue"]` once used. `used` and `typeRegistered` are no longer returned.
- **Counters**: the record page's `counters` collection has `source: {resource: "numberSeriesCounter", field:
  "seriesId"}`; list them with `QUERY /numbering/counters` (read only: `scope`, `lastNumber`, `updatedAt`).
  `GET /numbering/series/{id}/counters` stays, with the next number as printed.
- **`setNext` action** (dialog: `nextNumber`) in `_meta.actions` for holders of `numbering.series.manage`, on
  series whose document type has no parameters (all of them today). `POST .../counters/set-next` now answers
  with the series, as `GET` shows it.
- Removed: `GET /numbering/series` (the list: use `QUERY`) and the screen's texts and value lists. So
  `NumberSeriesScreen`, its dialogs and `api/numbering.ts` can go; nothing needs an override.

---

## 2026-12-06: staff, sales staff and commissions

- **Sales invoices** gain `salesStaffId` on the header (in the `general` section) and on each line (a new line
  column; null means "the invoice's"), and read-only `staffId` (who posted it, in the `posting` section). A new
  invoice starts with the user's own sales staff record (`GET /sales/invoices/new`).
- **Posting** now needs a sales staff member on every line: `422 lines[i].salesStaffId: SALES_STAFF_REQUIRED`
  or `SALES_STAFF_DISABLED` (`code`). Show them on the line's field, as other posting refusals.
- **A posted invoice offers `reassignSalesStaff`** (`POST /sales/invoices/{id}/reassign-sales-staff`): a dialog
  with its two parameters from `/meta` (`salesStaffId`, a lookup; `lineNo`, optional). Answers with the invoice.
  A posted invoice's `_meta.actions` is no longer empty for holders of `sales.salesStaff.reassign`.
- **New resources**: `salesStaff` (`/sales/sales-staff`), `commissionPlan` (`/sales/commission-plans`, a document
  with its `rates` lines, like the sales setup), `commissionEntry` (`/sales/commission-entries`, read only). All
  generic lists and forms.
- **Two reports** for the generic report page: `salesCommissions` and `salesByStaff`, each row drilling down.

---

## 2026-12-06: discounts, limits and approvals by PIN

- **Sales invoice lines** gain `discountPercent` or `discountAmount` (one or the other), `discountReasonCode`,
  `priceOverrideReasonCode`, and read-only `listPrice`, `orderDiscountAmount`, `approvedByUserId`; the header
  gains `discountPercent` or `discountAmount`, `discountReasonCode`, and read-only `discountApprovedByUserId`,
  `lineDiscountTotal`, `orderDiscountTotal`. The layout has a `discount` section, the new line columns, and the
  two totals in the summary; `lineAmount` and `subtotal` are now after discounts.
- **The approval dialog**: a save (or `/calculate`) refused with `APPROVAL_REQUIRED` on any field means "above
  your limit". Ask for a supervisor's user number and PIN, then send **the same body again** with
  `"approval": {"userNo", "pin"}` at the top level. `approval: INVALID_APPROVAL` (wrong PIN) and
  `approval: APPROVER_LIMIT_EXCEEDED` belong in that dialog; `429 LOGIN_RATE_LIMITED` after 5 wrong PINs.
  The `params` (`what`, `value`, `limit`) let the dialog say "15 % : votre limite est 10 %". Never keep the
  PIN after the request.
- **`PUT /auth/me/pin`** `{"currentPassword", "pin"}` (`null` removes it): a "My PIN" entry next to "Change
  password".
- **New resources** `reasonCode` (`/pricing/reason-codes`) and `discountLimit` (`/pricing/discount-limits`, one
  per role): generic list and forms. The reason code fields on lines are plain codes for now: a lookup filtered
  on `kind` (`DISCOUNT` or `PRICE_OVERRIDE`) would help.

---

## 2026-12-06: product barcodes

- **New resource `productBarcode`** (`/masterdata/product-barcodes`, generic entity routes and forms): `productId`,
  `barcode` (create-only), `quantity` (units per scan), `isPrimary`. The product page's layout lists them in a
  `barcodes` collection. Errors to show on the field: `INVALID_CHECK_DIGIT`, `INVALID_FORMAT`, `BARCODE_IN_USE`
  (`productNo`), `PRIMARY_REQUIRED`. The server moves the primary flag between a product's barcodes itself:
  reload the list after a save.
- **`GET /masterdata/products/lookup?code=...`**: what a scanner (which types into the focused field) or a typed
  code is, by barcode then product number, with `quantity`. For a product picker that accepts a scan.
- Shelf labels now print the primary barcode when the product has one.

---

## 2026-12-06: filling price changes, shelf labels

- **Two record actions on a draft price change**, in `/meta` with their parameters, so the generic action
  dialog works: `addCategory` (`productCategoryId`, required) adds the category's enabled products at their
  current price; `adjustPrices` (`percent`, `ending`, `rounding` `UP`/`NEAREST`/`DOWN`, `productCategoryId`,
  all optional but a percentage or an ending is needed) sets the new prices. Both answer with the change; send
  the `version` you hold to get `409 VERSION_CONFLICT` with `current` if someone changed it. Save unsaved
  edits first: they work on the stored draft.
- **A line sent without `newPrice`** now starts at its current price instead of failing `REQUIRED`.
- **Printing a price change gives its shelf labels** (`can.print` on `priceChange`); a draft or a cancelled
  change answers `409 NOT_APPROVED_YET`, so offer it on approved and applied changes.

---

## 2026-12-06: dated prices and price changes

- **Products: `unitAmount` and `currencyId` are now create-only.** A PATCH with either is `422 READ_ONLY`;
  `/meta` shows them as not updatable, so a generic form greys them out on an existing product. The price
  changes through a price change (below); `unitAmount` always shows today's regular price.
- **Price history**: a new read-only resource `productPrice`, `QUERY /pricing/prices` (filter on `productId`),
  newest first: `priceType`, `unitPrice`, `startsOn`, `endsOn`, `sourceType` (`INITIAL`, `PRICE_CHANGE`),
  `sourceId` (the price change). On the product page, a FactBox `prices` lists the 5 latest.
- **Price changes**: a document at `/pricing/price-changes` (menu group `pricing`), the generic document form
  works for it. Header `effectiveDate`, `description`; lines `productId`, `newPrice`, and read-only
  `currentPrice`, `changePercent`, `unitCost`, `marginPercent` filled by `/calculate`. Warnings
  `DATE_IN_PAST`, `BELOW_COST`, `NO_CHANGE`, `PRODUCT_DISABLED`.
- **Actions** (in `/meta`, with confirmations and bulk): `approve` on a draft, `cancel` on an approved change.
  Approving one dated today applies it at once (status `APPLIED`); a later date waits for the job, which
  runs every 15 minutes. Refusals: `409 NOT_A_DRAFT`, `409 NOT_APPROVED` (both with `current`, like
  `VERSION_CONFLICT`), `409 CONFLICTING_CHANGE`, `422 effectiveDate: DATE_IN_PAST`.
- **Sales invoice lines** default to the price on the invoice date: a backdated invoice gets the old price.

---

## 2026-12-05: deleting a number series

- **`DELETE /numbering/series/{id}?version=N`** (`204`), with `manage`: only a series that hasn't issued numbers
  and isn't the default. Each series' `_meta.can` has a new `delete` saying exactly that: show the button
  from it. Refusals: `409 NUMBER_SERIES_IN_USE`, `409 NUMBER_SERIES_IS_DEFAULT`, `409 VERSION_CONFLICT`. A
  deleted series disappears from the list and its code stays taken.
- A built-in default series created on first use now has `createdBy` = the SYSTEM user, not `null`.

---

## 2026-12-05: every field filterable and sortable; idempotency keys

- **`Idempotency-Key` retries** (`POST /gl/journal-entries`, and the POS sale later): a retry no longer has to
  send byte-identical JSON. Key order, spacing and number formatting (`1.5` / `1.50`) don't matter; array
  order and string values still do. Safe to rebuild the body from state when retrying.

- **`/meta`**: `filterable` and `sortable` are now true on almost every field (with `operators`), the standard
  ones included (`version`, `createdAt`, `createdBy`, `updatedAt`, `updatedBy`); `deletedAt` is neither.
  Nothing to change if the client already reads both flags per field; filter pickers and sortable columns
  just offer more.
- **Default `listColumns`** no longer follow those flags: readable fields minus the id, version, audit and
  soft-delete columns. Only GL journal lines get a different default
  (they now list `debit`, `credit`, `description`, `dimensionSetId` too).

---

## 2026-12-05: screen fields and per-row `_meta`

The contract is in API_GUIDE.md: section 11 (`screens`, `fields`), 7 (scheduler), 8 (numbering), 12 (members).
What this lets the client drop:

- **Field lists** (`SPEC`, `READ_ONLY`, `RUN`): each screen has `fields`, by group, in the same shape as a
  resource's fields, so `FieldInput` renders them as they are. Scheduler: `schedule`, `runNow`, `run`,
  `jobType`; numbering: `series`, `setNext`, `counter`, `documentType`; members: `member`. `writable` is
  for this user (`scope`, a series' `documentType` and `code`: create only). New types: `json`, `map`;
  new keys: `multiple`, `visibleWhen`.
- **`allowedOn`**: every schedule has `_meta.can` (`update`, `delete`, `run`, `history`), every series
  `_meta.can` (`update`, `setNext`, `history`) and `_meta.locked` (`pattern`, `mode`, `startValue` once
  used), in lists too. The same checks as the routes.
- **`isRunning` / `isFailure`**: each run has `isFinished` and `isFailure`; a schedule has `lastFailed`.
- **Clearing the cron expression**: `cronExpression` and `interval` have `visibleWhen` on `scheduleType`.
  Don't send the hidden one: when the type changes, the server clears the one it doesn't use (sending a
  value for it is still `NOT_ALLOWED`).

---

## 2026-12-05 (newest): the number series screen

The contract is in API_GUIDE.md: section 8 ("For the client's screen") and section 11 (`screens`).

- **`/meta` describes document numbering** as a screen, `numberSeries` (path `/numbering`), in a new menu
  group "Séries de numéros" (`system.numbering`). Build its pages on the existing `/numbering` routes:
  series (list, form, history) with their counters and "set the next number", and the document types.
- `can`: `manage`, `history`: hide what is false. `texts` labels every field of a series, a counter and a
  document type by its API name, plus headings, buttons and two explanations (`typeNotRegistered`,
  `frozenWhenUsed`). `values` labels `mode`, names each document type by key (`documentType`), and each
  counter parameter (`parameter`, only when some type has one: none today).

---

## 2026-12-05 (latest): the scheduler's screen

The contract is in API_GUIDE.md: section 7 ("For the client's screen") and section 11 (`screens`).

- **`/meta` describes the scheduler** as a screen, `schedule` (path `/scheduler`), in a new menu group
  "Tâches planifiées" (`system.scheduling`). Build its pages on the existing `/scheduler` routes: schedules
  (list, form, preview of the next runs, "run now", history) and the run history.
- `can`: `manage`, `run`, `system`, `history`: hide what is false. `texts` labels every field of a schedule,
  a run and a job type by its API name, plus headings and buttons. `values` labels every code the API
  returns (`scope`, `scheduleType`, `misfirePolicy`, run `status` and `lastStatus`, `trigger`, a job type's
  `jobScope`), and `job` names each job type by its key, in the user's language.
- A screen's permission may now be one of several: this one shows to holders of `scheduler.schedule.read`
  **or** `scheduler.system.manage`. Nothing changes in the `screens` shape.

---

## 2026-12-05 (later still): FactBoxes, sales statistics, KPIs

Branch `feat/factboxes`. The contracts are in API_GUIDE.md: section 11 (`layout.factboxes`, report `hidden`
and figure `drillDown`), 11b (`kpis`), 13 (statistics).

- **FactBoxes (D16)**: `layout.factboxes` beside a record. A report one: fill the link from the record, `GET`
  the report, show its figures (each may have a `drillDown`). A list one: `QUERY` with its filter and
  `limit`, show `columns`, offer "See all". Today: a customer's "Ventes" and "Dernières factures", an
  invoice's customer statistics.
- **Reports**: `hidden: true` ones stay out of the menu; figures-only reports have no rows and no export.
  New in the sales menu: "Statistiques des ventes" (net sales, invoices, credit notes for a period).
- **KPIs**: `/home` groups have `kpis` (today "Ventes du mois"): a value with its format and currency,
  and a link to the report.

---

## 2026-12-05 (late): field importance, counts, Role Center

Branch `feat/role-center`. The contracts are in API_GUIDE.md: section 6 (count), section 11 (`layout`), section 11b (`/home`).

- **Field importance (D14)**: each layout section has `promoted` and `additional` besides `fields` (which is
  unchanged). Collapsed sections show their promoted fields in the header; additional fields go behind
  "Show more". Today: sales invoices, customers, accounts.
- **Counts (D15)**: `QUERY {path}/count` on every list, with the list's body: `{"count", "more"}` (at most
  10,000, then `more`). Use it for Navigate lines ("Écritures de journal (2)") and a filtered list's total.
- **Role Center (D15)**: `GET /home` gives the cues the user can read, by module, each with its count and
  a ready-to-run list link (dates already filled in). Clicking a cue opens that list with the link's filter.
  Hiding and ordering cues is a user preference keyed by the cue's `key`. No KPIs or shortcuts yet.

---

## 2026-12-05 (night): drill-downs and Navigate

Branch `feat/drill-down`. The contract is in API_GUIDE.md, "Links" under `/meta`.

- **One shape, the link**, in three places: a report's `drillDown` (a row opened) and each column's
  `drillDown` (a cell clicked), a field's `drillDown`, and a resource's `navigate: [{label, link}]`. Write
  one resolver: fill each `{"row": path}` from the clicked row (or open record), `{"param": name}` from the
  report's current parameters, `{"value": x}` as is; skip the row when its `unless` path is true; then open
  the report, the record (for `{"record": {"by", "resources"}}`, the resource named for the row's type;
  none: not clickable) or the list `QUERY`.
- **Reports**: in the trial balance, a row and its amounts open the account ledger for the same dates and
  dimension filter (not on headings); in the account ledger, a line opens its journal entry and the new
  "Document d'origine" column opens the invoice or credit note. Show clickable cells as links.
- **Fields**: a journal entry's `sourceNo` opens its document.
- **Navigate**: a sales invoice's `navigate` has "Écritures de journal": a button (or a Navigate pane)
  that opens the journal entries list with the link's filter, the posting and any reversal.
- `null` or absent means not clickable, including when the user can't read the target.

---

## 2026-12-05 (evening): work date and time zones

Branch `feat/work-date`. The contract is in API_GUIDE.md, `GET` / `PATCH /auth/me`.

- **`GET /auth/me`** now has `timeZone`, `today` and `workDate` (null unless set); `user.timeZone` is the
  user's own choice (null: the company's). Login's `user` has `timeZone` too.
- **Show timestamps in `timeZone`**, not the machine's: the API's instants stay UTC (`...Z`).
- **Work date**: offer "Set work date" (a date picker, and "Today" sending `null`) through
  `PATCH /auth/me {"workDate": "2026-11-30"}`. While `workDate` is set, show it in the status bar or a
  banner, like NAV. It is per session: a new login starts at today.
- **Dialog defaults**: an action or report parameter with `"default": "workDate"` in `/meta` starts at
  `workDate ?? today` from `/auth/me` (today: GL Reverse's posting date, the GL reports' "to"). `GET /new` of a
  sales invoice already fills `invoiceDate` with it.
- **User settings**: a time zone picker (`PATCH /auth/me {"timeZone": "America/Vancouver"}`, `null` to follow the
  company), next to the language. IANA region ids; an invalid one is `422 UNKNOWN_TIME_ZONE` on `timeZone`.
- **Company settings**: the generic record screen shows the new `timeZone` field (general section); a picker
  over IANA regions would be friendlier than a text box.

---

## 2026-12-05 (later): bulk print

Branch `feat/bulk-print`. The contract is in API_GUIDE.md, under the sales invoice PDF.

- `/meta` resources now have `printBulk`: `null`, or `{path, max}` (today `salesInvoice`:
  `/sales/invoices/pdf/bulk`, `max` 30).
- With rows selected in a list whose resource has `printBulk`, offer **Print**: `POST {printBulk.path}` with
  `{"ids": [...]}` (and `"language"` from the print dialog, as for one document), `?download=true` for Save.
  The answer is one PDF; show it in the preview window like a single document.
- Read the `X-Skipped-Ids` header (exposed by CORS): when present, say which rows weren't printed
  (`13:NOT_FOUND`: deleted since the list loaded) and reload the list. `404 NOTHING_TO_PRINT`: none could be.
- More than `max` ids is `422 TOO_MANY_IDS`: cap the selection or print in batches. It takes about a third of
  a second per document, so show progress for a big selection.

---

## 2026-12-05: bulk actions (posting selected invoices)

Branch `feat/bulk-actions`. The contract is in API_GUIDE.md, "Actions on selected rows".

- Each action in `/meta` now has `bulk`: `null`, or `{path, max, confirm}`. Today only `salesInvoice`'s `post`
  has one (`/sales/invoices/post/bulk`, `max` 200).
- With rows selected in a list, offer the actions that have `bulk`. Disabling rows whose `_meta.actions` lack
  it is optional: the list rows have no `_meta`, and the server reports each refusal anyway.
- Ask `bulk.confirm` first, replacing `{count}` yourself (it is the only placeholder).
- `POST {bulk.path}` with `{"ids": [...]}` (plus `"params"` for an action with a dialog). More than `max`
  ids is `422 TOO_MANY_IDS`: split, or cap the selection.
- The answer is `200` with one result per id: show a summary ("8 posted, 2 refused") and each refusal's
  `error.detail` (or its field `errors` on a 422), then reload the list. Nothing was undone for the ids that
  passed.

---

## 2026-12-04 (later): printing invoices and credit notes

Branch `feat/pdf`.

- `/meta` resources now have `can.print`: true on `salesInvoice`, false elsewhere for now. Show **Print**
  (and **Save as PDF**) on a record whose resource says so.
- `GET {path}/{id}/pdf` answers the PDF `inline` (open it in the preview window), with its name
  (`Facture INV-000123.pdf`) in `Content-Disposition`; `?download=true` makes it an `attachment` for Save.
- `?language=en` (or `fr`) prints in the other language, e.g. for an English customer: offer the choice in
  the print dialog, defaulting to the user's language. Anything else is `422 INVALID_VALUE` on `language`.
- A draft prints with `BROUILLON` across the page and the customer's current address; a cancelled invoice
  with `ANNULÉE`. Nothing to do on the client.
- `503 PDF_UNAVAILABLE`: the server's PDF service is down; say so, nothing else is affected.

---

## 2026-12-04: the company's print settings and logo

Branch `feat/pdf`. What PDFs say about the company is now set on the company's own record, and every PDF
(reports and lists today, invoices next) prints the legal name and the logo.

- **New fields on `company`** (the usual `PATCH /company/companies/{id}`): `legalName`, `phone`, `email`, the
  address (`addressLine1`, `addressLine2`, `city`, `provinceCode`, `postalCode`, `countryCode`, default `CA`),
  `gstNumber`, `qstNumber`. `/meta` lays them out in two new sections, `print` and `address`; the generic
  record screen shows them with no change. Errors as for customers (`UNKNOWN_PROVINCE`, postal code
  `A1A 1A1`) and `INVALID_FORMAT` for a GST/QST number that isn't `123456789 RT0001` / `1234567890 TQ0001`.
- **A custom `logo` tab** on the company record (`"custom": true`, texts `upload`, `remove`, `hint`, `none`):
  add an override for it.
  - Show: `GET /company/companies/{id}/logo` (the image, its own Content-Type; `404 LOGO_NOT_FOUND`: show
    `none`).
  - Upload: `PUT` the same path with the file as the body (not JSON, not multipart) and its
    `Content-Type` (`image/png`, `image/jpeg`). Check the size first (500 KB). Answers
    `{contentType, width, height, bytes}`. Refusals are 422 on `logo`: `IMAGE_TOO_LARGE`, `UNSUPPORTED_IMAGE`,
    `INVALID_IMAGE`, `REQUIRED`; put the message under the picker.
  - Remove: `DELETE` the same path (204), after a confirmation.
  - Hide upload and remove when `can.update` is false. The history tab shows logo changes as
    `image/png 240 x 80`.

---

## 2026-12-03 (later): list PDFs

Branch `feat/pdf`. `QUERY {path}/export?format=pdf` now works on every list, with the same body as the xlsx
(the list's filter, sort, search and visible `columns`).

- The page: the company's name, the list's name, the search typed, "Filtrée : Oui" when a filter applies and
  the row count, then the table. The filter's conditions aren't written out yet.
- At most 5,000 rows (`422 TOO_MANY_ROWS` on `format`, `params.max`): offer the xlsx. `503 PDF_UNAVAILABLE`
  when the PDF service is down.
- Show it like a report PDF (preview window, Print, Save); the file name is in `Content-Disposition`.

---

## 2026-12-03 (later): report export and report PDFs

Branch `feat/pdf`. Every report can now be downloaded as xlsx, csv or pdf.

```
GET {report.path}/export?format=xlsx&from=2026-01-01&to=2026-03-31   (the report's own parameters)
```

- `/meta` lists the formats on each report: `"export": ["csv", "xlsx", "pdf"]`. Add
  `export: Array<'csv' | 'xlsx' | 'pdf'>` to `MetaReport` and offer them on the report page.
- **pdf** (added the same day): the page to preview, print or send, in the user's language (company name,
  title, parameters, figures, then the table; "Page X de Y" on every page). Show it in a preview window
  (Chromium's PDF viewer) with Print and Save. At most 5,000 rows (`422 TOO_MANY_ROWS` on `format`: offer the
  xlsx). `503 PDF_UNAVAILABLE` when the server's PDF service is down (staging until it's turned on): say so
  and offer the xlsx.
- Send the parameters the report page would send. A bad one is refused exactly as the report refuses it
  (`400 INVALID_PARAMETER`, `422 REQUIRED`...); `format` missing or unknown: `422 INVALID_VALUE` on `format`.
- The answer is the file, named in `Content-Disposition` as for list exports (`Balance de vérification
  2026-12-03.xlsx`); the same saving code works.
- `xlsx` (offer it for Excel): the report's title, the parameters given, the currency and the figures above
  the table; rows indented by level, headings in bold, a totals row; amounts are numbers at the currency's
  decimals. `csv`: the table and a `Total` row only (no figures).
- Nothing else changed: the report routes answer the same JSON as before.

---

## 2026-12-03: the quick asks, list export, and what was dropped

Branch `feat/client-asks`. `apiVersion` is still 1: everything below adds keys or routes, except
`presentation`, which is removed.

### Summary for the "Server asks" table

| Ask | Status | Client work |
|---|---|---|
| Filter patterns (`like`) | Done | Drop the "refused" fallback; send `like` when `operators` lists it (it now does on every string field). |
| Quick entry | Done | None: `MetaField.quickEntry` is now sent where declared. |
| Report money | Done | Read `currencyField` on report columns and figures. **Not the same meaning as on fields**, see below. |
| Report lookups | Done | New `lookup` on parameters: build a picker. |
| Presentation | Removed | Delete `presentation` from `MetaResource` in `api/types.ts` (it is required there today). |
| Export | Done (csv, xlsx) | New route; save the file. |
| Infinite scroll | No server change needed | Use `page.hasMore` and `offset`; see the notes. |
| Saved views | Not planned server-side | Keep them in preferences (`views.<resource>@<companyId>`), as today. |
| Live refresh | **Dropped** | Remove it from the asks and from Phase 2; lists refresh on demand (F5 / Refresh). |
| Bulk actions | Done (posting sales invoices) | Read `bulk` on actions; post selected rows; show per-row results. |
| Drill-downs, Navigate | Done (GL reports, journal entry source, sales invoice Navigate) | One link resolver for report rows and cells, fields and `navigate`. |
| Work date | Done (with company and user time zones) | Set and show the work date; fill `"default": "workDate"` params; show timestamps in `/auth/me` `timeZone`. |
| Printing | Done (reports, lists, invoices, bulk print) | See the 2026-12-03, 12-04 and 12-05 entries; receipts come with POS. |

### Filter patterns: the `like` operator

Every string field's `operators` in `/meta` now includes `"like"`.

```json
{ "where": { "field": "name", "op": "like", "value": "w*od" } }
```

- `*` is any run of characters, `?` exactly one, `\` takes the next character literally (`\*`, `\?`, `\\`).
  Everything else is literal, `%` and `_` included. Case-insensitive, like `contains`.
- `422 INVALID_VALUE` for an empty pattern, a value that isn't a string, or a pattern ending with a lone `\`.
- The client's NAV filter syntax maps one to one: `w*od`, `*ood`, `wo?d`. The current fallback (`*x*` as
  `contains`, `x*` as `startsWith`, anything else refused) can go; `contains` / `startsWith` still work.

### Quick entry

`quickEntry` appears on a field (header fields and line columns alike) only when the server declares it:
`false` means Enter skips the field (Tab still reaches it), `true` makes a multi-line text an Enter stop.
Declared so far: sales invoices' `creditedInvoiceId` and `billToAddressLine2`, customers' `addressLine2`.
Nothing to change: `RecordView` and `CollectionGrid` already read it.

### Report money: `currencyField` on columns and figures

Money columns and figures of a report now carry `currencyField`. Both GL reports send `"currency"`.

**It means something else than on a field:**

| Where | `currencyField` points at | Example |
|---|---|---|
| A resource's field (`MetaField`) | a currency **id**, on the row (or its parent) | `"currencyId"`, `"invoice.currencyId"` |
| A report's column or figure (`ReportColumn`, `ReportFigure`) | a currency **code**, from the **root of the report's answer**, the same for every row | `"currency"` -> `"CAD"` |

So for a report: `code = get(answer, column.currencyField)`, then format every money cell of that column with
it. Without `currencyField`, use the company's currency, as before. Add `currencyField?: string` to
`ReportColumn` and `ReportFigure`.

### Report lookups: pickers on string parameters

A string parameter that names a record by one of its fields now says so:

```json
{ "name": "accountNo", "type": "string", "required": true,
  "lookup": { "resource": "glAccount", "field": "accountNo",
              "where": [ { "field": "isHeading", "value": false } ] } }
{ "name": "value", "type": "string",
  "lookup": { "resource": "glDimensionValue", "field": "code",
              "where": [ { "field": "dimension.code", "param": "dimension" } ] } }
```

- Show a picker over `resource` (the usual `QUERY {path}`, titles from `/meta` as for references) and put the
  chosen row's `field` in the parameter. The parameter stays a string: typing a value by hand still works.
- `where` narrows the picker, each entry an `equals` condition: `{field, value}` a fixed value,
  `{field, param}` the current value of another parameter of the same form. Leave a `{field, param}` condition
  out while that parameter is empty. When it changes, the dependent value is probably stale: clear it.
- `field` paths may go through a relation (`dimension.code`); send them as they are in the `QUERY` filter.
- No `lookup` (the caller can't read that resource): keep the text box.
- Declared on both GL reports: `accountNo` (accounts that aren't headings, which the ledger refuses anyway),
  `dimension` (dimensions by code), `value` (values of the chosen dimension). Action parameters can carry
  `lookup` too; none does yet.

Type sketch:

```ts
interface ParamLookup {
  resource: string
  field: string
  where: Array<{ field: string; value: string | number | boolean } | { field: string; param: string }>
}
// MetaParam: lookup?: ParamLookup
```

### Presentation: removed

`/meta` no longer sends `presentation` on resources. The client already opens every record in a modal and
ignores it; only the type is left: remove `presentation: 'modal' | 'page'` from `MetaResource`.

### Export: any list as csv or xlsx

```
QUERY {path}/export?format=xlsx        (or format=csv)
Content-Type: application/json
{ "where": ..., "sort": ..., "search": "...", "columns": ["productNo", "name", "unitAmount"] }
```

- Available on every resource the list screen can list (it is registered next to each generic `QUERY`,
  documents included), with the same permission as the list.
- The body is the list's own: send what the list sends, without worrying about `page` (ignored: the file has
  every matching row). `columns` is the visible columns in their current order (field names, at most 100).
  Without it, the resource's `listColumns`.
- The answer is the file. Its name is in `Content-Disposition` (exposed by CORS):
  `attachment; filename="Produits 2026-12-03.xlsx"; filename*=UTF-8''Produits%202026-12-03.xlsx`.
  Prefer `filename*` (UTF-8, accents) and fall back to `filename`.
- Values are as the list shows them, in the user's language: references by their title, enum values by their
  label, labelled headers. Timestamps are UTC, and their header says so.
- **Offer xlsx for Excel.** Its numbers, dates and booleans are real cells, so it opens right in any Excel.
  A CSV opened by double-click in a French Excel lands in one column (Excel expects `;` there); the CSV is for
  other tools: comma, `.` decimals, UTF-8 with a BOM, `Oui` / `Non`.
- Errors (422, the usual body): `TOO_MANY_ROWS` on `where` with `params.max` (50,000: ask the user to filter),
  `INVALID_VALUE` on `format`, `UNKNOWN_FIELD` on `columns[i]`.

A sketch, from the main process (the token stays there):

```ts
const res = await fetch(`${base}${resource.path}/export?format=xlsx`, {
  method: 'QUERY',
  headers: { Authorization: `Bearer ${token}`, 'X-Company-Id': companyId, 'Content-Type': 'application/json' },
  body: JSON.stringify({ ...listBody, page: undefined, columns: visibleColumns })
})
if (!res.ok) throw await apiError(res) // same error shape as every other route
const name = fileNameFrom(res.headers.get('Content-Disposition')) // filename* first
const { filePath } = await dialog.showSaveDialog(win, { defaultPath: name })
if (filePath) await fs.promises.writeFile(filePath, Buffer.from(await res.arrayBuffer()))
// "Open in Excel": write to the temp folder, then shell.openPath(filePath)
```

### Infinite scroll: nothing new on the server

Paging already gives what it needs: ask for the next page at `offset + limit` while `page.hasMore` is true
(`limit` up to 200), as `HistoryTab` does with `useInfiniteQuery`.

- Rows added or removed while the user scrolls shift the later pages: a row can come twice or be skipped.
  Drop rows whose `id` is already loaded; a refresh starts again from offset 0.
- Very deep offsets get slower (MySQL reads the rows it skips). Fine for these lists today; the server would
  add cursor paging (`page.after` / `page.next`) if a big list needs it. Tell us if one does.

### Not changed

Everything else in `/meta`, the list and record routes, the documents and the reports is as it was.
