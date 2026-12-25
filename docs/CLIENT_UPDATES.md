# Server updates for the desktop client

What changed on the server that `stempy-erp-desktop` can use, newest first. Each entry maps to a row of the
client's `docs/ROADMAP.md` "Server asks" table. The full contracts are in [API_GUIDE.md](API_GUIDE.md); the
design notes in [ARCHITECTURE.md](ARCHITECTURE.md) §23.15. An entry the client has built leaves this file (git history
keeps it).

---

## 2026-12-25 (latest): the cart's payments among its lines, finished transactions as headers

Contract in API_GUIDE §13l, §13m and §13p. **Breaking** at the till (the first four points) and in the back office.

- **`cart.lines` now holds the payments too**, after the products: `lineKind: "PAYMENT"` with `description` (the
  tender's name), `paymentAmount`, `paymentStatus`, `paymentReference`, `cardLast4`, `tenderTypeId`. Show products and
  payments in one list from it. A payment line's `productId`, `quantity`, `unitPrice`, `lineAmount`... are null.
- **Check every loop over `cart.lines`**: count, total and edit the product lines only (`lineKind !== "PAYMENT"`).
  A test like `lineKind !== "SALE"` no longer means "brought back".
- **The cart in the answers of `/complete` and `/void` has no `lines`**: it is finished, a header. It has `lineCount`,
  `payments` and the completion fields. Keep the lines you had on screen, or show the receipt's `layout.plain`. The
  completion fields (`receiptNo`, `completedAt`, `invoiceId`, `paidAmount`, `changeGiven`, `voidedAt`...) are absent,
  not null, on a live cart.
- **A return's `lineId` is the `id` of a line of `GET /pos/receipts/{id}`**, which is no longer the id the line had in
  its cart: never keep a cart line's id to bring it back later. Same for a price adjustment.
- **`paymentStatus`** says if a payment counts: only `APPROVED` does. Voided and refused ones stay in the list, to
  strike out or hide.
- **`checkout` doesn't change**: `checkout.payments[].id` is the id of the payment's line. Voiding, reading and
  cancelling a payment use the same routes.
- **`PATCH` with `lines`**: a payment can be sent back as `{id}` or left out, it stays either way. Any other field on it
  is `422 UNKNOWN_LINE`; a new `PAYMENT` line is `422 INVALID_VALUE`: use `POST .../payments`.
- **A cart answer's `_meta.locked` is `["*"]`**: it describes the read-only back-office record, not the till. Don't
  use it to disable the cart; `status` and the routes' answers say what may change.
- **Back office, live carts**: open and suspended carts and quotes are a new resource, `posCart` at
  `/pos/active-carts`, with its lines table (products and payments). Add it to the menu. A cart keeps its id when it
  finishes, and its history follows.
- **Back office, transactions**: `posTransaction` at `/pos/transactions` holds completed and voided ones only, a header
  with its payments table and, as FactBoxes from `/meta`, the products sold, the linked entries (invoice, credit notes,
  GL and customer ledger entries), its receipt prints, the customer's balance and statistics.
  When `invoiceId` or `registerEntryId` is null (voided, or nothing sold), show that list empty without a query.
- **`posTransactionLine` and `/pos/transaction-lines` are gone**: the products are `postedSalesInvoiceLine`, now also a
  list at `/sales/posted-invoice-lines`. `salesRegisterLink` is one too, at `/sales/register-links`.
  `posPayment` at `/pos/payments` stays, for finished transactions.

## 2026-12-24: card payments on a mock terminal

Client ask "Card payments on the terminal (Moneris)", against a mock. Contract in API_GUIDE §13m and §13z.

- **`settings.cardTerminal`** in `GET /pos/till-setup`: `NONE` (as before, `reference` and `cardLast4` required) or
  `MOCK`, the server's setting. Worth a "test mode" mark on the payment screen: nobody is charged.
- **With `MOCK`, send `{tenderTypeId, amount}` alone** for a card, refunds included: drop `MOCK_CARD`. `reference` and
  `cardLast4` from the till are then `422 NOT_APPLICABLE`.
- **The payment comes back `PENDING`**: show "waiting for the terminal" with a Cancel button, and read
  `GET /pos/carts/{id}/payments/{paymentId}` about every second until it is `APPROVED`, `DECLINED`, `TIMED_OUT` (show
  `terminalMessage`) or `CANCELLED`. Every answer is the cart's, as today.
- **`POST /pos/carts/{id}/payments/{paymentId}/cancel`**; `409 PAYMENT_NOT_PENDING` when the terminal was faster.
- **`409 PAYMENT_PENDING`** on anything else done to the cart meanwhile. A till that restarts finds the pending payment
  in `GET /pos/carts/current`: go back to waiting.
- **`409 VOID_REFUSED`**: the terminal wouldn't void; the payment stays approved.
- **To try each case**, pay part of a cart with exactly `1.01` (declined), `1.02` (no answer, 30 seconds) or `1.03`
  (approved, its void refused). Anything else is approved after 5 seconds.
- **Payment `status`** has four new values: don't list the ones that failed as money taken.
- **Still to come, with the real terminal**: which card was read, a register without a terminal or with one that is
  down. Keep the ask for those.

## 2026-12-23: prices, categories and stock in the product list

Client ask "Product list at the till". Contract in API_GUIDE §13l (the catalog) and §13z (`POST /pos/availability`).

- **`GET /pos/catalog`**: products gain `unitPrice` (one sales unit, today, before taxes; null when deleted or in another
  currency) and `productCategoryId`; the page gains `categories` (`{id, code, name, isEnabled, isDeleted, changedAt}`),
  kept by `id` like the two other lists. Display only: the cart's price is the one charged.
- **A cursor already kept works**: the server reads everything again from it once, so every product gets its price.
  Nothing to clear.
- **`POST /pos/availability {productIds}`** (at most 200): per product `available` here, `others` (each other site) and
  `nextReceipt`. Ask for the rows on the screen, not the whole list. Quantities are in the stock unit (`unitCode`), not
  the sales unit the price is for.
- **`nextReceipt`** comes only when the store has less than one, and is mostly a delay ("2 days if ordered today"): only
  `source: "MANUAL"` is a date someone was told.
- Products without stock to show (services) are left out of the answer. Pictures are for later.

## 2026-12-23: the store account stays signed in on a till

Client ask "Store account session on a till". Contract in API_GUIDE §13i ("The store account's session on a till") and §4.

- **At the first PIN sign-in**, not at the login, the account's session becomes the till's: 90 days, no idle timeout.
  "Stay signed in" works as it is; no `X-Device-Key` is needed at `POST /auth/login`.
- **`idleTimeoutSeconds` can be null** in `GET /auth/session` (none): `bridge.ts` types it `number`. `expiresAt` says when
  the store password will next be needed, there and in the sign-in's answer.
- **From then on the account's token needs the till's `X-Device-Key`** on every route but `GET /auth/session` and
  `POST /auth/logout`, else `403 DEVICE_NOT_PAIRED`; so that code no longer comes from the POS routes only. The client
  already sends the key whenever a company is chosen.
- **It works in the till's company only**: `403 COMPANY_ACCESS_DENIED` in another. Don't offer the company switch there.
- **It ends with the pairing**: unpairing, pairing again or disabling the workstation answers `401 SESSION_INVALID`, as
  does disabling the store account.

## 2026-12-23: paid in and out by reason, the drawer's kick, slips and printed reports

Client asks "Paid in and paid out" and "Drawer kick and slips". Contract in API_GUIDE §13k, §13e and §13n.

- **Breaking**: `POST /pos/drawer/paid-ins` and `/paid-outs` no longer take `accountId` (`422 UNKNOWN_FIELD`). Both need
  `reasonCode`, of the new kind `PAID_IN` or of `PAID_OUT`; the account is the reason's.
- **`REASON_WITHOUT_ACCOUNT`** on `reasonCode`: the back office has not set the reason's account yet. The shipped
  `ADD_CHANGE`, `DELIVERY` and `SUPPLIES` start that way. Show the message; the till can't fix it.
- **`layout`, `printer`, `escpos`** beside the fields of the answers of `/pos/drawer/open`, `/drops`, `/paid-ins`,
  `/paid-outs`, `/no-sales`, `/x-report`, `/close` and `/last-report`. Send `escpos` through `printer.print` when it isn't
  null. `layout` is null when the job only opens the drawer (`/open`, `/no-sales`): there is nothing to preview.
- **No separate print route** for the X and Z reports: the job is in the report's answer. Send it when the cashier asks.
- **`POST /pos/drawer/close/kick`** (`pos.session.close`): opens the drawer for the closing count. Call it when the count
  screen opens, not on each redraw: each call is recorded.
- **A receipt opens the drawer** for any payment whose tender type has `opensDrawer`: cheques now do too, not cash alone.
- **`/meta`**: `reasonCode` has `glAccountId`.

## 2026-12-23: what a till reads, without back-office permissions

Client asks "What a till needs", "Drawer movements", "Small texts", "Who is a store account" and "Store account title".
Contract in API_GUIDE §13z, §13k and §4.

- **`GET /pos/till-setup`** on a POS token with `pos.sale.make` alone: payment buttons, reason codes, the store's
  settings, the currency, sales staff, tax exemption types and the store's sellable locations. Read it at each sign-in
  with `If-None-Match` (`304` when unchanged). It replaces `/pos/tender-types` and `/pricing/reason-codes` at the till:
  store accounts no longer need `posAdmin.tenderType.read`, `pricing.reasonCode.read` or `masterdata.customer.read`.
- **`GET /pos/customers?search=&limit=`**: by number, name or phone, enabled only, 2 characters or more. Creating a
  customer at the till is still to come.
- **The cart's `_refs.customerId`** is always filled.
- **`GET /pos/drawer/movements`** with `pos.sale.make`: the open session's movements, without totals.
- **`storeAccount: {siteId}`** on a company in the login, `GET /auth/session` and `GET /auth/me` answers when the user is
  an enabled store account there; absent otherwise. Offer the POS only then, on a workstation of that store.
- **`/meta`**: `storeAccount` has `title: "userId"`, `subtitle: "siteId"`.
- **Text**: once stock is at or below zero, `NOT_AVAILABLE` says "none of PR0001 available at MTL", `params.available` 0.

## 2026-12-23: discount limits and approvals at the till

Client asks "Approved discount refused on a scan" and "Approval on scans". Contract in API_GUIDE §13l and §13o.

- **Fixed**: a discount in percent is compared as given, so an approved 20 % no longer comes back as
  `APPROVAL_REQUIRED` when the cents round up; one in dollars may be what the limit rounds to. Lines, the cart and
  back-office invoices alike.
- **Fixed**: in an exchange, the cart's discount is counted on the sale lines only, not on the total less the returns.
- **`approval` on `POST /pos/carts/{id}/scans` and `/resume`**, as on the `PATCH`. Both can answer `422
  APPROVAL_REQUIRED` when a price dropped since the discount was approved: ask for the supervisor and send the same
  request again. A refused resume leaves the cart suspended.

## 2026-12-23: editing customer orders (step 9f2)

POS step 9f2. Full contract in API_GUIDE §13y ("Editing an open order"); design in ARCHITECTURE §33.15 step 9f2.

- **"Change order" edits too**: after looking the order up, let the cashier tick lines to cancel, lines to change
  (`replaceLineIds`), or nothing (to add lines only), then `POST /pos/carts/{id}/order-change`. The reason is asked only
  when lines are cancelled outright.
- **Changed lines** come back as cart lines with `replacesOrderLineId`: show them as the order's, with the price and
  the source editable (`unitPrice` with a reason, `locationId`), the quantity, product and unit locked
  (`REPLACEMENT_FIXED`). To change a quantity, cancel the line and add another.
- **New lines**: scan as usual into the change cart.
- **The total**: what is left to pay on the order after the edit (`changeOpenTotal` + lines − `changeDepositsHeld`).
  Above zero, a payment is an optional deposit (not on account); below zero, refund or transfer as before.
- **Completing**: new refusals `REASON_REQUIRED`, `DEPOSIT_BELOW_MINIMUM` (offer more deposit or an approval; params
  `minimum`, `deposit`), and `NOTHING_TO_CHANGE` now comes here instead of at the order-change call.
- **Order lines**: `addedTransactionId` and `replacedByLineId` on customer order lines (open and posted).
- **Receipts**: the added lines print as lines, the cancelled ones under "Cancelled".

## 2026-12-23: cancelling customer orders (step 9f1)

POS step 9f1. Full contract in API_GUIDE §13y; design in ARCHITECTURE §33.8 and §33.15 step 9f1.

- **A "Change order" action**: on an empty cart, look the order up (as for a pickup), tick the lines to cancel (or
  "Cancel the whole order": `cancelOrder: true`), pick a reason (kind `ORDER_CANCEL`), then
  `POST /pos/carts/{id}/order-change {version, orderId, lineIds, cancelOrder, reasonCode}`. With nothing ticked, it gives
  back what an overpaid order's deposits hold beyond its open lines (since 9f2, `NOTHING_TO_CHANGE` is answered at
  completion).
- **The deposits**: the cart shows `cancelledTotal` and `depositRefund` (`total` below zero: refund it in tenders, not on
  account), or, with `transferOrderId` (another open order of the customer), `transferAmount` and a zero total.
- **Approval**: completing needs `pos.customerOrder.cancel`; else send `approval: {employeeNo, pin}`.
- **Any store**: orders change at any store unless the POS setup's new `orderChangesAnyStore` is off (then
  `ORDER_OF_ANOTHER_STORE`): add it to the POS setup screen ("Customer orders" section).
- **Reloads**: nothing is applied to the order before completion; after a reload, `GET /pos/carts/current` gives back
  the change cart and its payments: restore the screen from it rather than from local state.
- **Refusals to show**: `CHANGE_ALONE`, `NOTHING_TO_CHANGE`, `ORDER_OF_ANOTHER_STORE`, per line `LINE_CANCELLED`,
  `LINE_FULFILLED`, `LINE_IN_ANOTHER_CART`, the `transferOrderId` codes, and at completion `ORDER_CHANGED` (choose again).
- **Pickups**: a cancelled line shows `cancelled` and `cancelledOn`, and is refused with `LINE_CANCELLED`.
- **Posted orders**: a done order (fulfilled or cancelled, no deposit left) moves to `/pos/posted-customer-orders`; looking
  it up for a pickup or change answers `422 orderId NOT_FOUND`.
- **X and Z**: a new `sales.depositRefunds` count and total.
- **Receipts**: "ORDER CHANGE" prints on its own; post-void is refused.

## 2026-12-23: pickups of customer orders (step 9e)

POS step 9e. Full contract in API_GUIDE §13x; design in ARCHITECTURE §33.8 and §33.15 step 9e.

- **A "Pickup" action**: on an empty cart, look the order up with `GET /pos/carts/pickup?orderNo=` (scan or type the
  number on the order's receipt). Show its lines with `ready`, `fulfilled` and `heldByCartId`; let the cashier tick the
  ready ones, then `POST /pos/carts/{id}/pickup {version, orderId, lineIds}` (no `lineIds`: every ready line). The cart
  shows `pickupTotal`, `depositApplied` and the `total` left to pay; pay and complete as a sale, on account included.
- **Refusals to show**: `PICKUP_ALONE`, `NOT_A_PICKUP` (a delivery: the back office posts it), `ORDER_OF_ANOTHER_STORE`,
  `NOTHING_READY`, the per-line `LINE_NOT_READY`, `LINE_FULFILLED`, `LINE_IN_ANOTHER_CART`, and at completion
  `PICKUP_CHANGED` (pick again).
- **Statuses**: a customer order is `OPEN`, `PARTLY_FULFILLED`, `FULFILLED` or `CANCELLED`: drop `PARTLY_READY` and
  `READY` if you used them.
- **X and Z**: a new `sales.pickups` `{transactions, total, depositApplied}`; pickups aren't in the sales count.
- **Receipts**: a pickup's prints on its own ("PICKUP"); post-void is refused (`ORDER_RECEIPT`).

## 2026-12-23: deposits on customer orders (step 9d2)

POS step 9d2. Full contract in API_GUIDE §13w; design in ARCHITECTURE §33.8 and §33.15 step 9d2.

- **Pay on an order's cart**: Pay works again while "Order" is on (any tender but on account: `422 NOT_ON_ACCOUNT`).
  What is paid when it completes is the deposit; it doesn't have to cover the total.
- **The minimum**: below the store's `minimumDepositPercent`, **Take order** answers `409 DEPOSIT_BELOW_MINIMUM`
  (params `minimum`, `deposit`): ask for an approval (`approval: {employeeNo, pin}` in the complete body) or more money.
- **A deposit later**: a "Pay on an order" action: `POST /pos/carts {"depositOrderId", "orderPayment"}` (the customer
  comes from the order), pay it in full, complete it. Show `DEPOSIT_EXCEEDS_BALANCE` with its `balance`.
- **X and Z**: a new `sales.deposits` count and total.
- **Receipts**: the deposit, deposits to date and what is left print on their own; post-void is refused on these
  receipts (`409 ORDER_RECEIPT`): hide it.

## 2026-12-23: customer orders at the till (step 9d1)

POS step 9d1. Full contract in API_GUIDE §13v; design in ARCHITECTURE §33.8 and §33.15 step 9d1.

- **An "Order" toggle on the cart**: `PATCH /pos/carts/{id} {"version", "isOrder": true}`. It needs a customer (not
  the walk-in) and sale lines only, and can't be on with "Quote". While it is on, show **Take order**:
  `POST /pos/carts/{id}/complete`; what was paid first is its deposit (9d2, above).
- **Pickup or delivery**: `fulfillment` `PICKUP` (default) or `DELIVERY`, a `requestedDate`, and for a delivery the
  `delivery*` address (prefilled from the customer). A delivery is taxed at its province: the totals change.
- **A source per line**: a line's `locationId`, a sellable location of the store's site (`InventoryApi` locations of
  the site); none: the store's default. Show the availability there if you have it.
- **After completion**: the cart has `customerOrderId`; print with the receipts route (it shows the order number,
  pickup or delivery). The back office has `/pos/customer-orders` (read-only, `posAdmin.customerOrder.read`) and the
  sales orders it made show `customerOrderNo` and are read-only.

## 2026-12-23: quotes at the till (step 9c)

POS step 9c. Full contract in API_GUIDE §13u; design in ARCHITECTURE §33.8 and §33.15 step 9c.

- **A "Quote" toggle on the cart**: `PATCH /pos/carts/{id} {"version", "isQuote": true}`. It needs a customer (not the
  walk-in) and sale lines only; while it is on, hide or disable Pay and Suspend (`409 CART_IS_QUOTE`).
- **Save quote** instead of Pay: `POST /pos/carts/{id}/quote {"note"}`, then print with the receipts route (kind
  `QUOTE`, never a copy). The register is free again.
- **A "Quotes" list** beside the suspended carts: `GET /pos/carts/quotes` (any store, newest first), searchable by
  number (scan the quote's barcode), customer and date. Open one with resume; it keeps its prices.
- **Selling a quote**: switch the toggle off, remove what the customer doesn't take, pay and complete. Show
  `quoteNo` on the cart, and a line's `quotedOn` as "quoted price".

## 2026-12-23: closing a sales order, done orders (step 9b3)

POS step 9b3. Full contract in API_GUIDE §13 ("Sales orders"); design in ARCHITECTURE §33.15 step 9b3 and §35.9.

- **A `close` record action** on an open order (`sales.salesOrder.close`): `POST /sales/orders/{id}/close` with an
  optional `{"version", "reason"}`. Ask for a reason in the confirmation if you like; it is optional.
- **Done orders leave `/sales/orders`** for a new read-only list, `/sales/posted-orders` (status `POSTED` or `CLOSED`,
  plus `completedAt`, `completedBy`, `closeReason`), as posted invoices do. After a post answered `"done": true`, or a
  close, open the order from there; its history continues across the move.
- **"Open sales orders"** is now simply `/sales/orders`.

## 2026-12-23: posting a sales order (step 9b2)

POS step 9b2. Full contract in API_GUIDE §13 ("Sales orders"); design in ARCHITECTURE §33.15 step 9b2.

- **A `post` record action** on an open order (`sales.salesOrder.post`): `POST /sales/orders/{id}/post` with
  `{"version", "lineIds", "postingDate"}`, all optional (left out: every line not posted yet, today). It posts one
  invoice of whole lines and answers the invoice's id and number with the order as it now is. A screen to pick the
  lines is the client's choice; without one, the action posts everything left.
- **Order lines show what they posted to**: `postedInvoiceId` (a reference to the posted invoice), `postedInvoiceLineId`,
  `postedAt`.
- **An order with a posted line is read only** (`_meta.can.update` and `delete` false); what is left is posted later
  or closed (9b3).

## 2026-12-23: back-office sales orders (step 9b1)

POS step 9b1. Full contract in API_GUIDE §13 ("Sales orders"); design in ARCHITECTURE §33.8 and §33.15 step 9b.

- **A new document, `/sales/orders`** (permission `sales.salesOrder.*`), on the generic document screens: the same
  header and line fields as a sales invoice (pricing, discounts, taxes, tax exemption, sales staff), plus `orderNo`
  (read only, `SO-000001`, given at the first save), `orderDate` (today when left out), `requestedDate`, and a required
  `locationId` (the setup's default on a new order). No due date, no credit notes.
- **Reservations per line**: `GET /sales/orders/{id}/reservations` gives each inventory line's `reserved`,
  `backorder` and `status` (`PENDING` shown as "waiting" for up to a minute after a save, then `RESERVED` or
  `BACKORDERED`). Refresh it after a save rather than expecting the answer in the save's response.

## 2026-12-23: reservations (step 9a)

POS step 9a, the first part of customer orders. Full contract in API_GUIDE §13c ("Reservations"); design in
ARCHITECTURE §30.5 and §33.15 step 9a.

- **Two read-only lists** (permission `inventory.reservation.read`), on the generic list and record screens:
  `/inventory/demands` (what each order line wants, and its status: `PENDING` shown as "waiting", `RESERVED`,
  `BACKORDERED`) and `/inventory/reservations` (what each line holds). The client writes nothing here: documents
  say what they want as they are saved, from step 9b, and a server job allocates every minute.
- **Availability** (`/inventory/availability`, the cart's warnings): `reserved` is now real, so `available` drops as
  orders hold stock. The response shape doesn't change.
- **A new warning, `RESERVED_STOCK_TAKEN`**, comes with step 9b's postings. Nothing to build yet.

## 2026-12-22: tax exemptions at the till (step 8b)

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
