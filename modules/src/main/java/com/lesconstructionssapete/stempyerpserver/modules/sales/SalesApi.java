package com.lesconstructionssapete.stempyerpserver.modules.sales;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.modules.tax.TaxApi.TaxKind;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;

/**
 * Public API of the sales module, published in the ServiceRegistry. Other
 * modules write to the sales register through it (docs/ARCHITECTURE.md
 * §28.12), in the transaction that completes what the entry records: the POS
 * at a transaction's completion (§33.15 step 4d). The POS also creates and
 * posts its sale's invoice through it, and records the payment in the
 * customer ledger (§33.6). No permission is checked: the caller checked its
 * own. What it writes is recorded as created by {@code rc.userId()}.
 */
public interface SalesApi {

  /** What a sales register entry records (docs/ARCHITECTURE.md §28.12). */
  enum RegisterSourceType {
    /** A completed POS transaction: a sale, a pickup, a deposit, a return, any mix of them (§33.4). */
    POS_TRANSACTION,
    /** A sales order posted outside the POS (§33.8). */
    SALES_ORDER,
    /** A back-office invoice or credit note posted. */
    SALES_INVOICE,
    /**
     * A back-office payment, or its reversal (§33.15 step 7): a source of
     * customer ledger entries only, never of a register entry.
     */
    SALES_PAYMENT
  }

  /** What a sales register entry posted, one link each (docs/ARCHITECTURE.md §28.12). */
  enum RegisterLinkKind {
    INVOICE,
    CREDIT_NOTE,
    GL_ENTRY,
    CUSTOMER_LEDGER_ENTRY,
    STORED_VALUE_ENTRY
  }


  /** What a credit check found (§33.15 step 7). */
  enum CreditOutcome {
    /** Within the limit, or not raising what is owed. */
    OK,
    /** The customer has no credit limit: no buying on account. */
    NO_ACCOUNT,
    /** The balance plus the amount would be above the limit. */
    OVER_LIMIT
  }

  /**
   * A customer's credit as a check saw it, in the base currency.
   *
   * @param limit     null: no account
   * @param balance   what is open on the ledger, owed above zero
   * @param amount    what the check was for
   * @param available the limit less the balance (below zero when already over); null without a limit
   */
  record CreditStanding(CreditOutcome outcome, BigDecimal limit, BigDecimal balance, BigDecimal amount,
      BigDecimal available) {

    public boolean ok() {
      return outcome == CreditOutcome.OK;
    }
  }

  /** One register entry, with what it posted; returns its id. */
  long register(UnitOfWork uow, RequestContext rc, RegisterEntry entry);

  /**
   * Creates an invoice and posts it at once (§28.12): it goes straight to
   * the posted tables, as a draft posted by POST /sales/invoices/{id}/post
   * would (taxes recalculated on its date, its gapless number, stock and
   * cost of goods sold, commissions, the GL entry, the customer ledger's
   * INVOICE entry, SalesInvoicePosted), but writes no register entry: the
   * caller writes its own, for the whole transaction. Refusals are posting's
   * (422 on {@code lines[i]...}, 409 SALES_SETUP_INCOMPLETE,
   * INVENTORY_SETUP_INCOMPLETE, INSUFFICIENT_STOCK, PERIOD_CLOSED...); the
   * caller's transaction rolls back with them.
   */
  PostedSale postSale(UnitOfWork uow, RequestContext rc, Sale sale);

  /**
   * A payment in the customer ledger (§33.6), applied to the entry it pays
   * (an invoice's): a PAYMENT entry below zero; returns its id.
   */
  long recordPayment(UnitOfWork uow, RequestContext rc, LedgerPayment payment);

  /**
   * Money given back in the customer ledger (§33.6, §33.10), applied to the
   * entry it refunds (a credit note's): a REFUND entry above zero; returns
   * its id. {@code payment.amount()} above zero.
   */
  long recordRefund(UnitOfWork uow, RequestContext rc, LedgerPayment payment);

  /**
   * A deposit taken at the till on a customer order (§33.8, §33.15 step
   * 9d2): a DEPOSIT entry below zero in the customer ledger, naming its
   * order, open until the order's invoices apply it (step 9e). Deposits are
   * held on their order, not on the account: the customer's balance, ageing,
   * statements and applications leave them out (the caller's GL entry
   * credits the deposits liability, not receivables). Returns its id.
   * {@code deposit.amount()} above zero.
   */
  long recordDeposit(UnitOfWork uow, RequestContext rc, Deposit deposit);

  /**
   * Money leaving a customer order's deposits (§33.15 step 9f1): a
   * DEPOSIT_RETURN entry above zero naming the order, applied to its open
   * deposits, the oldest first; out of the account as deposits are. The
   * caller refunds it in tenders or records it as a deposit on another order.
   * Returns its id. {@code deposit.amount()} above zero, at most what the
   * order's deposits hold.
   */
  long recordDepositReturn(UnitOfWork uow, RequestContext rc, Deposit deposit);

  /** A deposit to record, in the base currency; {@code sourceId} and {@code sourceNo} the POS transaction. */
  record Deposit(long customerId, LocalDate date, RegisterSourceType sourceType, long sourceId, String sourceNo,
      BigDecimal amount, long customerOrderId) {
  }

  /**
   * A payment on account taken at the till (§33.15 step 7d): a PAYMENT entry
   * below zero in the customer ledger ({@code payment.appliedToEntryId()}
   * ignored), applied to the customer's open entries, the oldest due date
   * first, as a back-office payment without applications is (§33.15 step
   * 7b1); what is left stays open as a credit on the account. Returns the
   * entry and the receivables account the caller's GL entry credits. 409
   * SALES_SETUP_INCOMPLETE (param missing) without a receivables account.
   */
  AccountPayment payOnAccount(UnitOfWork uow, RequestContext rc, LedgerPayment payment);

  /**
   * Whether the customer may owe {@code amount} more on account (§33.15 step
   * 7): their credit limit against what is open on their ledger, in the base
   * currency. The customer's row is locked until the caller's transaction
   * ends, so two sales on account of one customer are checked one after the
   * other; the caller writes what raises the balance in the same
   * transaction. Refuses nothing itself: the caller decides what a NO_ACCOUNT
   * or OVER_LIMIT means (an approval at the till). Empty for no live customer
   * of the company.
   */
  Optional<CreditStanding> creditCheck(UnitOfWork uow, long companyId, long customerId,
      BigDecimal amount);

  /**
   * When an invoice of {@code date} to the customer is due (§33.15 step 7):
   * the date plus the customer's payment days, else the sales setup's
   * default, else 30, as a back-office draft's is filled.
   */
  LocalDate dueDate(UnitOfWork uow, long companyId, long customerId, LocalDate date);

  /**
   * What returning units of posted invoice lines comes to (§28.7, §33.10),
   * as a credit note of them would credit it if it posted now: per ask, in
   * order, each from what the asks before it left of its line. A quantity of
   * 0 gives what remains. Asks of lines of several invoices are fine. One
   * quote per ask, in the asks' order: null for an unknown line, or one of a
   * credit note. An ask with a {@code toUnitPrice} is a price adjustment
   * (§33.10, step 5c): what remains brought down to that unit price for each
   * unit remaining, no units (ReturnAsk).
   */
  List<ReturnQuote> quoteReturns(UnitOfWork uow, long companyId, List<ReturnAsk> asks);

  /**
   * Creates a credit note of a posted invoice and posts it at once (§28.12),
   * as postSale does an invoice: its lines RETURN credits of the invoice's,
   * priced from what remains of them (§28.7: the amount and the taxes pro
   * rata, the last units taking the rest), the stock back at the cost it
   * left at to {@code locationId}, the commissions clawed back, the credit
   * note's GL entry and its customer ledger entry applied to the invoice's.
   * A line with an amount is a PRICE credit of it (a price adjustment,
   * §33.10): no stock, its taxes pro rata. No register entry. Refusals are
   * posting's (422 lines[i].quantity CREDIT_EXCEEDS_SOLD, lines[i].unitPrice
   * CREDIT_EXCEEDS_LINE, 409 INVOICE_NOT_CREDITABLE...).
   */
  PostedSale postCredit(UnitOfWork uow, RequestContext rc, Credit credit);

  /**
   * Creates a credit note of no invoice and posts it at once (§28.7,
   * §33.10: a return without a receipt), as postSale does an invoice: its
   * lines as given (no list price, the price credited), taxed on its date,
   * its goods back to {@code sale.locationId()} at the location's average
   * cost, the commissions clawed back from each line's sales staff (or the
   * credit note's), its GL entry and its customer ledger entry. No register
   * entry. {@code sale}'s amounts are positive, as a credit note's are.
   */
  PostedSale postReturn(UnitOfWork uow, RequestContext rc, Sale sale);

  /**
   * A sales order made by a customer order at the register (§33.8, §33.15
   * step 9d1), written as given: its number from the sales.order series, its
   * lines with the cart's prices, discounts and shares of the cart's
   * discount, taxed here on its date at its place of supply (each order
   * rounds its own taxes, so orders split from one cart may differ from it
   * by a cent). It reserves at once, as a saved order does (§30.5). The back
   * office then reads and posts it but doesn't change, delete or close it.
   * 409 PLACE_OF_SUPPLY_REQUIRED without a place of supply.
   */
  PlacedOrder placeOrder(UnitOfWork uow, RequestContext rc, OrderToPlace order);

  /**
   * @param discountPercent the cart's discount as a percentage, or null; given as an amount, the order's is
   *                        the sum of its lines' shares
   */
  record OrderToPlace(long customerOrderId, String customerOrderNo, long customerId, long currencyId,
      LocalDate orderDate, LocalDate requestedDate, String placeOfSupply, long locationId, Long salesStaffId,
      BigDecimal discountPercent, String discountReasonCode, TaxExemption taxExemption,
      List<OrderLineToPlace> lines) {

    public OrderToPlace {
      lines = List.copyOf(lines);
    }
  }

  /** A line as the cart priced it: lineAmount after its own discount and its share of the cart's. */
  record OrderLineToPlace(long productId, String description, BigDecimal quantity, long unitOfMeasureId,
      BigDecimal unitQuantity, BigDecimal stockQuantity, BigDecimal listPrice, BigDecimal unitPrice,
      String priceOverrideReasonCode, BigDecimal discountPercent, BigDecimal discountAmount,
      String discountReasonCode, BigDecimal orderDiscountAmount, String taxCategoryCode, BigDecimal lineAmount,
      Long salesStaffId) {
  }

  /**
   * What posting these lines of a sales order now would invoice (§33.15
   * step 9e), taxed on {@code date} as posting taxes them. Empty for no open
   * sales order of the company. 409 NOT_A_LINE_OF_THE_ORDER,
   * LINE_ALREADY_POSTED, PLACE_OF_SUPPLY_REQUIRED. Locks the order.
   */
  Optional<OrderLinesQuote> quoteOrderLines(UnitOfWork uow, long companyId, long salesOrderId, List<Long> lineIds,
      LocalDate date);

  /** A quote of lines to post, in the order's currency. */
  record OrderLinesQuote(BigDecimal subtotal, BigDecimal gstAmount, BigDecimal hstAmount, BigDecimal qstAmount,
      BigDecimal pstAmount, BigDecimal taxTotal, BigDecimal total) {
  }

  /**
   * Lines of a customer order's sales order picked up at the till (§33.8,
   * §33.15 step 9e), posted on {@code date} as the back office posts them
   * (POST /sales/orders/{id}/post: an invoice of whole lines, their stock
   * leaving with their reservations, the order done with its last lines),
   * the customer order's open deposits applied to the invoice, the oldest
   * first. No register entry and no credit check: the caller writes and
   * checks its own. Refusals are posting's.
   */
  PostedOrderLines postOrderLines(UnitOfWork uow, RequestContext rc, long salesOrderId, List<Long> lineIds,
      LocalDate date);

  /**
   * The invoice of the lines picked up ({@code sale.amounts()} as the
   * register would have them, the deposits applied counted) and what the
   * customer order's deposits settled of it, in the base currency.
   *
   * @param orderDone the sales order's last lines: it moved to the posted orders
   */
  /**
   * Lines of a sales order made by a customer order cancelled with it
   * (§33.15 step 9f1), what they reserved released; the order closed (its
   * close reason {@code reason}) once nothing is left to post. 409
   * ORDER_NOT_OPEN, PART_OF_A_CUSTOMER_ORDER (not a customer order's),
   * NOT_A_LINE_OF_THE_ORDER, LINE_ALREADY_POSTED, LINE_CANCELLED. Returns
   * whether the order is done.
   */
  boolean cancelOrderLines(UnitOfWork uow, RequestContext rc, long salesOrderId, List<Long> lineIds, String reason);

  /**
   * Lines added to a customer order's open sales order with their customer
   * order lines (§33.15 step 9f2), as the cart priced them, after its last:
   * taxed on {@code date} at the order's place of supply, its totals
   * raised, reserved at once. 409 ORDER_NOT_OPEN, PART_OF_A_CUSTOMER_ORDER,
   * PLACE_OF_SUPPLY_REQUIRED. Returns the lines' ids in the order given.
   */
  List<Long> addOrderLines(UnitOfWork uow, RequestContext rc, long salesOrderId, List<OrderLineToPlace> lines,
      LocalDate date);

  record PostedOrderLines(PostedSale sale, BigDecimal depositApplied, boolean orderDone) {
  }

  /** The order written: its id and number, its lines' ids in the order given, its totals. */
  record PlacedOrder(long orderId, String orderNo, List<Long> lineIds, BigDecimal subtotal, BigDecimal taxTotal,
      BigDecimal total) {
  }

  /**
   * A sale to invoice and post. Amounts in the currency's; the lines as
   * priced by the caller, with their discounts already taken off and the
   * document's discount spread over them (§32.5), the taxes recalculated at
   * posting. The discounts are kept on the invoice as they were given: the
   * caller checked its own limits.
   *
   * @param customerReference shown on the invoice: a POS receipt's number
   * @param salesStaffId      each line's sales staff member when it names none
   * @param discountPercent   the document's discount as given, or null
   * @param discountAmount    likewise
   * @param subtotal          after every discount
   * @param dueDate           null: the sale's date (paid at once); a sale on account's from the customer's
   *                          terms (dueDate below, §33.15 step 7c1)
   * @param taxExemption      the sale's tax exemption (§19.7), or null: posting takes its kinds of tax off
   */
  record Sale(LocalDate date, long customerId, long currencyId, String placeOfSupply, Long locationId,
      String customerReference, Long salesStaffId, BigDecimal discountPercent, BigDecimal discountAmount,
      String discountReasonCode, BigDecimal lineDiscountTotal, BigDecimal orderDiscountTotal, BigDecimal subtotal,
      BigDecimal taxTotal, BigDecimal total, List<SaleLine> lines, LocalDate dueDate, TaxExemption taxExemption) {

    public Sale {
      lines = List.copyOf(lines);
    }

    /** No tax exemption. */
    public Sale(LocalDate date, long customerId, long currencyId, String placeOfSupply, Long locationId,
        String customerReference, Long salesStaffId, BigDecimal discountPercent, BigDecimal discountAmount,
        String discountReasonCode, BigDecimal lineDiscountTotal, BigDecimal orderDiscountTotal, BigDecimal subtotal,
        BigDecimal taxTotal, BigDecimal total, List<SaleLine> lines, LocalDate dueDate) {
      this(date, customerId, currencyId, placeOfSupply, locationId, customerReference, salesStaffId,
          discountPercent, discountAmount, discountReasonCode, lineDiscountTotal, orderDiscountTotal, subtotal,
          taxTotal, total, lines, dueDate, null);
    }

    /** Due on its date. */
    public Sale(LocalDate date, long customerId, long currencyId, String placeOfSupply, Long locationId,
        String customerReference, Long salesStaffId, BigDecimal discountPercent, BigDecimal discountAmount,
        String discountReasonCode, BigDecimal lineDiscountTotal, BigDecimal orderDiscountTotal, BigDecimal subtotal,
        BigDecimal taxTotal, BigDecimal total, List<SaleLine> lines) {
      this(date, customerId, currencyId, placeOfSupply, locationId, customerReference, salesStaffId,
          discountPercent, discountAmount, discountReasonCode, lineDiscountTotal, orderDiscountTotal, subtotal,
          taxTotal, total, lines, null, null);
    }
  }

  /**
   * A document's tax exemption (§19.7).
   *
   * @param code   a tax exemption type's code
   * @param number the certificate's number; required when the type says so
   * @param holder whose certificate it is, when not the customer's (a walk-in); null: the customer
   */
  record TaxExemption(String code, String number, String holder) {
  }

  /**
   * A line of a sale: a product in a unit with its conversion to the stock
   * unit (§33.17), its prices, its discount as given and its share of the
   * document's (§32.5), its amount after both, the tax it had when priced.
   */
  record SaleLine(long productId, String description, BigDecimal quantity, Long unitOfMeasureId,
      BigDecimal unitQuantity, BigDecimal stockQuantity, BigDecimal listPrice, BigDecimal unitPrice,
      String priceOverrideReasonCode, BigDecimal discountPercent, BigDecimal discountAmount,
      String discountReasonCode, BigDecimal orderDiscountAmount, String taxCategoryCode, BigDecimal lineAmount,
      BigDecimal taxAmount, Long salesStaffId, LocalDate priceDate, String priceDateReasonCode) {
  }

  /**
   * Units of a posted invoice line to price as returned; or, with
   * {@code toUnitPrice}, a price adjustment of it: what remains of it
   * brought down to that price per unit remaining (quantity ignored).
   */
  record ReturnAsk(long invoiceLineId, BigDecimal quantity, BigDecimal toUnitPrice) {

    public ReturnAsk(long invoiceLineId, BigDecimal quantity) {
      this(invoiceLineId, quantity, null);
    }

    /** A price adjustment of the line down to {@code unitPrice}. */
    public static ReturnAsk priceDownTo(long invoiceLineId, BigDecimal unitPrice) {
      return new ReturnAsk(invoiceLineId, BigDecimal.ZERO, unitPrice);
    }

    public boolean isPrice() {
      return toUnitPrice != null;
    }
  }

  /**
   * A return priced (§28.7).
   *
   * @param invoiceStatus   POSTED, or CANCELLED once credited in full
   * @param salesStaffId    who the line was allocated to
   * @param sold            the units sold
   * @param remaining       the units that remained before this ask (a price adjustment's: the units held)
   * @param unitPrice       what remained per unit remaining, 4 decimals (a price adjustment's: what was paid per
   *                        unit held); null when none remain
   * @param amount          what the ask's units come to (a price adjustment's: what it credits, 0 when the price
   *                        isn't lower)
   * @param taxes           their taxes by kind, from the line's snapshot
   * @param exceeds         more units asked than remain
   */
  record ReturnQuote(long invoiceLineId, long invoiceId, String invoiceNo, String invoiceStatus, long customerId,
      LocalDate invoiceDate, Long productId, String description, Long unitOfMeasureId, BigDecimal unitQuantity,
      BigDecimal stockQuantity, String taxCategoryCode, Long salesStaffId, BigDecimal sold, BigDecimal remaining,
      BigDecimal unitPrice, BigDecimal amount, Map<TaxKind, BigDecimal> taxes, BigDecimal taxAmount,
      boolean exceeds) {
  }

  /**
   * A credit note of {@code creditedInvoiceId} to create and post, dated
   * {@code date}, bringing its stock back to {@code locationId}.
   *
   * @param customerReference shown on the credit note: a POS receipt's number
   */
  record Credit(LocalDate date, long creditedInvoiceId, Long locationId, String customerReference,
      List<CreditLine> lines) {

    public Credit {
      lines = List.copyOf(lines);
    }
  }

  /**
   * Units of a line of the credited invoice returned; {@code salesStaffId}
   * null: the line's own, so its commission is clawed back from who earned it.
   * With an {@code amount}: a PRICE credit of that much on the line (a price
   * adjustment, §33.10), {@code quantity} the units it covers, no stock.
   */
  record CreditLine(long creditedLineId, BigDecimal quantity, boolean returnToStock, Long salesStaffId,
      BigDecimal amount) {

    public CreditLine(long creditedLineId, BigDecimal quantity, boolean returnToStock, Long salesStaffId) {
      this(creditedLineId, quantity, returnToStock, salesStaffId, null);
    }
  }

  /**
   * The posted invoice.
   *
   * @param total                its total in its currency, as posted
   * @param receivablesAccountId what its entry debited: a payment credits it
   * @param ledgerEntryId        its INVOICE entry in the customer ledger
   * @param siteId               its location's site; null when it moved no stock
   * @param amounts              in the base currency, all of it on account
   *                             (a credit note's below zero)
   * @param customerId           who it was made to
   * @param lineIds              its lines' ids, in the order given
   */
  record PostedSale(long invoiceId, String invoiceNo, BigDecimal total, long journalEntryId, String journalEntryNo,
      long receivablesAccountId, long ledgerEntryId, Long siteId, RegisterAmounts amounts, long customerId,
      List<Long> lineIds) {

    public PostedSale {
      lineIds = List.copyOf(lineIds);
    }
  }

  /**
   * A payment to record. {@code amount} above zero, in the base currency;
   * {@code sourceId} and {@code sourceNo} the POS transaction and its
   * receipt.
   */
  record LedgerPayment(long customerId, LocalDate date, RegisterSourceType sourceType, long sourceId,
      String sourceNo, BigDecimal amount, Long appliedToEntryId) {
  }

  /**
   * A payment on account recorded: its ledger entry, the receivables account
   * it settles, and how much of it was applied to open entries (the rest
   * stays open as a credit).
   */
  record AccountPayment(long ledgerEntryId, long receivablesAccountId, BigDecimal applied) {
  }

  /**
   * A sales register entry. Amounts in the base currency, converted as the GL
   * entry was, signed as the sale: a return's or credit note's below zero.
   *
   * @param customerOrderId the customer order it belongs to (§33.8), with its
   *                        number; null: none
   * @param siteId          where the sale was made; null: none (nothing moved)
   * @param staffId         the user who made it
   */
  record RegisterEntry(LocalDate entryDate, RegisterSourceType sourceType, long sourceId, String sourceNo,
      long customerId, Long customerOrderId, String customerOrderNo, Long siteId, Long staffId,
      RegisterAmounts amounts, List<RegisterLink> links) {

    public RegisterEntry {
      links = List.copyOf(links);
    }
  }

  /**
   * @param gross          the lines before discounts
   * @param discount       the lines' and the document's discounts
   * @param net            before tax
   * @param paid           the tenders taken less those refunded
   * @param onAccount      left owing (§33.6)
   */
  record RegisterAmounts(BigDecimal gross, BigDecimal discount, BigDecimal net, BigDecimal tax, BigDecimal total,
      BigDecimal depositTaken, BigDecimal depositApplied, BigDecimal paid, BigDecimal changeGiven,
      BigDecimal cashRounding, BigDecimal onAccount) {

    /** A sale left wholly owing: no deposit, nothing paid, the total on account. */
    public static RegisterAmounts onAccount(BigDecimal gross, BigDecimal discount, BigDecimal net, BigDecimal tax,
        BigDecimal total) {
      return new RegisterAmounts(gross, discount, net, tax, total, BigDecimal.ZERO, BigDecimal.ZERO,
          BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, total);
    }
  }

  /** What an entry posted: an invoice, a GL entry..., by its id and number. */
  record RegisterLink(RegisterLinkKind kind, long targetId, String targetNo) {
  }
}
