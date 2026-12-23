package com.lesconstructionssapete.stempyerpserver.modules.sales;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Currency;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;

import com.lesconstructionssapete.stempyerpserver.modules.company.CompanyApi;
import com.lesconstructionssapete.stempyerpserver.modules.gl.GeneralLedgerApi;
import com.lesconstructionssapete.stempyerpserver.modules.gl.GeneralLedgerApi.JournalEntryRef;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryApi;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.customers.CustomersApi;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.customers.CustomersApi.CustomerInfo;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemsApi;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemsApi.ProductInfo;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesApi.RegisterLinkKind;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesApi.RegisterSourceType;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesRepository.LineTaxRow;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesRepository.Posted;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesRepository.PostingInvoice;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesRepository.PostingLine;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesRepository.PostingSetup;
import com.lesconstructionssapete.stempyerpserver.modules.sales.events.SalesInvoicePosted;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.ApplyCreditOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.FindLedgerEntryOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.InsertCreditDraftOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.InsertSaleDraftOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.InvoicesOfLinesOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.LoadCreditOriginalsOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.LoadCreditedLinesOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.RecordLedgerEntryOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.ApplyDepositsOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.LoadOpenDepositsOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.RecordRegisterEntryOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.FindInvoiceOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.LoadInvoiceForPostingOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.LoadPostingSetupOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.MarkInvoicePostedOperation;
import com.lesconstructionssapete.stempyerpserver.modules.tax.TaxApi;
import com.lesconstructionssapete.stempyerpserver.modules.tax.TaxApi.LineTax;
import com.lesconstructionssapete.stempyerpserver.modules.tax.TaxApi.LineTaxes;
import com.lesconstructionssapete.stempyerpserver.modules.tax.TaxApi.RateTotal;
import com.lesconstructionssapete.stempyerpserver.modules.tax.TaxApi.TaxKind;
import com.lesconstructionssapete.stempyerpserver.modules.tax.TaxApi.TaxLine;
import com.lesconstructionssapete.stempyerpserver.modules.tax.TaxApi.TaxRequest;
import com.lesconstructionssapete.stempyerpserver.modules.tax.TaxApi.TaxResult;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWorkFactory;
import com.lesconstructionssapete.stempyerpserver.platform.entity.CurrencyResolver;
import com.lesconstructionssapete.stempyerpserver.platform.error.ConflictException;
import com.lesconstructionssapete.stempyerpserver.platform.error.ResourceNotFoundException;
import com.lesconstructionssapete.stempyerpserver.platform.error.Validation;
import com.lesconstructionssapete.stempyerpserver.platform.error.ValidationFailedException;
import com.lesconstructionssapete.stempyerpserver.platform.events.EventBus;
import com.lesconstructionssapete.stempyerpserver.platform.numbering.DocumentNumbers;
import com.lesconstructionssapete.stempyerpserver.platform.numbering.NumberRequest;
import com.lesconstructionssapete.stempyerpserver.platform.security.PermissionChecker;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;
import com.lesconstructionssapete.stempyerpserver.shared.Money;

/**
 * Posts a draft sales invoice (docs/ARCHITECTURE.md §28.5), in one
 * transaction: lock it, recalculate its taxes (now errors, not warnings),
 * check the setup for what it uses, take the exchange rate of its date and
 * its gapless number, post the base-currency journal entry, then move the
 * draft to the posted tables under its id with what posting set (number,
 * rate, bill-to copy, tax snapshots, §28.12), audit it, write its sales
 * register entry and publish SalesInvoicePosted. Anything refused rolls back
 * everything, the number included. A draft posted meanwhile is 409
 * ALREADY_POSTED. Each line must go to an enabled sales staff member (its own, else
 * the invoice's), and earns them a commission entry (§33.11); the invoice
 * records who posted it as its staff. Its inventory lines move stock and
 * post their cost in the same entry (SalesStockService, §30.8).
 *
 * <p>
 * A credit note (§28.7) posts the same way with its own series (CN-000001)
 * and the mirror entry. One that credits an invoice locks that invoice
 * (credit notes of one invoice post one after the other), is taxed at its
 * date and converted at its rate, may not credit more than remains on it
 * (CREDIT_EXCEEDS_INVOICE), and adds its total to the invoice's credited
 * total, which cancels the invoice once credited in full.
 */
public class SalesPostingService {

  public static final String DOCUMENT_TYPE = "sales.invoice";
  public static final String CREDIT_NOTE_TYPE = "sales.credit-note";
  public static final String POST_PERMISSION = "sales.invoice.post";
  static final String READ_PERMISSION = "sales.invoice.read";

  private final UnitOfWorkFactory uowFactory;
  private final PermissionChecker permissions;
  private final CustomersApi customers;
  private final ItemsApi items;
  private final TaxApi taxes;
  private final CompanyApi company;
  private final CurrencyResolver currencies;
  private final GeneralLedgerApi generalLedger;
  private final DocumentNumbers numbers;
  private final EventBus eventBus;
  private final Clock clock;
  private final LoadInvoiceForPostingOperation loadInvoice;
  private final LoadPostingSetupOperation loadSetup;
  private final MarkInvoicePostedOperation markPosted;
  private final FindInvoiceOperation findInvoice;
  private final ApplyCreditOperation applyCredit;
  private final CommissionPostingService commissions;
  private final SalesStockService stock;
  private final InventoryApi inventory;
  private final RecordRegisterEntryOperation recordRegisterEntry;
  private final RecordLedgerEntryOperation recordLedgerEntry;
  private final FindLedgerEntryOperation findLedgerEntry;
  private final InsertSaleDraftOperation insertSaleDraft;
  private final LoadCreditOriginalsOperation loadOriginals;
  private final LoadCreditedLinesOperation loadCreditedLines;
  private final InsertCreditDraftOperation insertCreditDraft;
  private final InvoicesOfLinesOperation invoicesOfLines;
  private final CustomerCreditService credit;
  private final ApplyDepositsOperation applyDeposits;
  private final LoadOpenDepositsOperation openDeposits;

  SalesPostingService(UnitOfWorkFactory uowFactory, PermissionChecker permissions, CustomersApi customers,
      ItemsApi items, TaxApi taxes, CompanyApi company, CurrencyResolver currencies, GeneralLedgerApi generalLedger,
      DocumentNumbers numbers, EventBus eventBus, Clock clock, LoadInvoiceForPostingOperation loadInvoice,
      LoadPostingSetupOperation loadSetup, MarkInvoicePostedOperation markPosted, FindInvoiceOperation findInvoice,
      ApplyCreditOperation applyCredit, CommissionPostingService commissions, SalesStockService stock,
      InventoryApi inventory, RecordRegisterEntryOperation recordRegisterEntry,
      RecordLedgerEntryOperation recordLedgerEntry, FindLedgerEntryOperation findLedgerEntry,
      InsertSaleDraftOperation insertSaleDraft, LoadCreditOriginalsOperation loadOriginals,
      LoadCreditedLinesOperation loadCreditedLines, InsertCreditDraftOperation insertCreditDraft,
      InvoicesOfLinesOperation invoicesOfLines, CustomerCreditService credit, ApplyDepositsOperation applyDeposits,
      LoadOpenDepositsOperation openDeposits) {
    this.uowFactory = uowFactory;
    this.permissions = permissions;
    this.customers = customers;
    this.items = items;
    this.taxes = taxes;
    this.company = company;
    this.currencies = currencies;
    this.generalLedger = generalLedger;
    this.numbers = numbers;
    this.eventBus = eventBus;
    this.clock = clock;
    this.loadInvoice = loadInvoice;
    this.loadSetup = loadSetup;
    this.markPosted = markPosted;
    this.findInvoice = findInvoice;
    this.applyCredit = applyCredit;
    this.commissions = commissions;
    this.stock = stock;
    this.inventory = inventory;
    this.recordRegisterEntry = recordRegisterEntry;
    this.recordLedgerEntry = recordLedgerEntry;
    this.findLedgerEntry = findLedgerEntry;
    this.insertSaleDraft = insertSaleDraft;
    this.loadOriginals = loadOriginals;
    this.loadCreditedLines = loadCreditedLines;
    this.insertCreditDraft = insertCreditDraft;
    this.invoicesOfLines = invoicesOfLines;
    this.credit = credit;
    this.applyDeposits = applyDeposits;
    this.openDeposits = openDeposits;
  }

  /**
   * What a posting wrote, for SalesApi.postSale's caller. Amounts of
   * {@code amounts} in the base currency, signed as the sale.
   */
  /** @param depositApplied what the customer order's deposits settled of it (§33.15 step 9e); zero otherwise */
  record Outcome(long invoiceId, String invoiceNo, BigDecimal total, JournalEntryRef entry, long receivablesAccountId,
      long ledgerEntryId, Long siteId, SalesApi.RegisterAmounts amounts, long customerId, List<Long> lineIds,
      BigDecimal depositApplied) {
  }

  /**
   * @param expectedVersion the version the caller last read; null to post
   *                        the invoice as it stands
   */
  public void post(RequestContext rc, long invoiceId, Long expectedVersion) {
    permissions.require(rc, POST_PERMISSION);
    uowFactory.execute(uow -> post(uow, rc, invoiceId, expectedVersion, Source.INVOICE));
  }

  /**
   * Who a posting is for: what it checks and the register entry it writes.
   * POS: its caller (a POS completion) writes the transaction's entry and
   * checks the credit itself; INVOICE: a back-office invoice, its own entry;
   * an order's: a sales order's lines (§33.8), the entry the order's; a
   * pickup's (§33.15 step 9e): a sales order's lines posted by a POS
   * completion, which writes the entry and checks the credit.
   */
  record Source(RegisterSourceType type, OrderLines order) {
    static final Source POS = new Source(RegisterSourceType.POS_TRANSACTION, null);
    static final Source INVOICE = new Source(RegisterSourceType.SALES_INVOICE, null);

    static Source of(OrderLines order) {
      return new Source(RegisterSourceType.SALES_ORDER, order);
    }

    static Source pickup(OrderLines order) {
      return new Source(RegisterSourceType.POS_TRANSACTION, order);
    }

    boolean ownEntry() {
      return type != RegisterSourceType.POS_TRANSACTION;
    }
  }

  /**
   * A sales order an invoice posts lines of: its id and number, and the
   * order line behind each invoice line, by the invoice line's number; the
   * customer order that made it (§33.8), whose deposits the invoice takes.
   */
  record OrderLines(long orderId, String orderNo, Map<Long, Long> byLineNo, Long customerOrderId,
      String customerOrderNo) {
    OrderLines {
      byLineNo = Map.copyOf(byLineNo);
    }
  }

  /**
   * A sales order's lines posted as an invoice (§33.8, §33.15 step 9b2): the
   * draft written in the caller's transaction and posted as a back-office
   * invoice, its credit checked, each line's stock leaving with its
   * reservation, the register entry the order's (SALES_ORDER).
   */
  Outcome postOrder(UnitOfWork uow, RequestContext rc, SalesRepository.SaleDraft draft,
      List<SalesRepository.SaleDraftLine> lines, OrderLines order, boolean pickup) {
    long id = insertSaleDraft.execute(uow, new InsertSaleDraftOperation.Input(InvoiceKind.INVOICE, draft, lines));
    return post(uow, rc, id, null, pickup ? Source.pickup(order) : Source.of(order));
  }

  /**
   * SalesApi.postSale (§28.12): the sale written as a draft in the caller's
   * transaction, then posted as any draft, without a register entry of its
   * own. No other transaction ever sees the draft.
   */
  SalesApi.PostedSale postSale(UnitOfWork uow, RequestContext rc, SalesApi.Sale sale) {
    return postNew(uow, rc, InvoiceKind.INVOICE, sale);
  }

  /**
   * SalesApi.postReturn (§28.7, §33.10): a credit note of no invoice, its
   * lines as given, written as a draft in the caller's transaction and
   * posted as any unlinked credit note: taxed on its date, its goods back to
   * its location at the location's average cost.
   */
  SalesApi.PostedSale postReturn(UnitOfWork uow, RequestContext rc, SalesApi.Sale sale) {
    return postNew(uow, rc, InvoiceKind.CREDIT_NOTE, sale);
  }

  private SalesApi.PostedSale postNew(UnitOfWork uow, RequestContext rc, InvoiceKind kind, SalesApi.Sale sale) {
    Instant now = clock.instant();
    List<SalesRepository.SaleDraftLine> lines = new ArrayList<>();
    for (int i = 0; i < sale.lines().size(); i++) {
      SalesApi.SaleLine l = sale.lines().get(i);
      lines.add(new SalesRepository.SaleDraftLine(i + 1, l.productId(), l.description(), l.quantity(),
          l.unitOfMeasureId(), l.unitQuantity(), l.stockQuantity(), l.listPrice(), l.unitPrice(),
          l.priceOverrideReasonCode(), l.discountPercent(), l.discountAmount(), l.discountReasonCode(),
          l.orderDiscountAmount(), l.taxCategoryCode(), l.lineAmount(), l.taxAmount(), l.salesStaffId(),
          l.priceDate(), l.priceDateReasonCode()));
    }
    long id = insertSaleDraft.execute(uow, new InsertSaleDraftOperation.Input(kind, new SalesRepository.SaleDraft(
        rc.companyId(), sale.customerId(), sale.currencyId(), sale.date(), sale.placeOfSupply(), sale.locationId(),
        sale.customerReference(), sale.salesStaffId(), sale.discountPercent(), sale.discountAmount(),
        sale.discountReasonCode(), sale.lineDiscountTotal(), sale.orderDiscountTotal(), sale.subtotal(),
        sale.taxTotal(), sale.total(), sale.dueDate(),
        sale.taxExemption() == null ? null : sale.taxExemption().code(),
        sale.taxExemption() == null ? null : sale.taxExemption().number(),
        sale.taxExemption() == null ? null : sale.taxExemption().holder(), now, rc.userId()), lines));
    return posted(post(uow, rc, id, null, Source.POS));
  }

  private static SalesApi.PostedSale posted(Outcome o) {
    return new SalesApi.PostedSale(o.invoiceId(), o.invoiceNo(), o.total(), o.entry().id(), o.entry().entryNo(),
        o.receivablesAccountId(), o.ledgerEntryId(), o.siteId(), o.amounts(), o.customerId(), o.lineIds());
  }

  /** SalesApi.PostedSale of an outcome. */
  static SalesApi.PostedSale sale(Outcome o) {
    return posted(o);
  }

  /**
   * SalesApi.postCredit (§28.7, §28.12): a credit note of a posted invoice,
   * its lines RETURN credits of the invoice's lines (their product,
   * description, unit, tax category and sales staff the line's), written as
   * a draft in the caller's transaction and posted as any credit note:
   * posting locks the invoice and prices the lines from what remains of
   * theirs. A line with an amount is a PRICE credit of it (a price
   * adjustment): no stock, its unit price the amount per unit it covers.
   * 409 INVOICE_NOT_CREDITABLE for an invoice that isn't a posted one; 422
   * lines[i].creditedLineId NOT_A_LINE_OF_THE_INVOICE.
   */
  SalesApi.PostedSale postCredit(UnitOfWork uow, RequestContext rc, SalesApi.Credit credit) {
    long companyId = rc.companyId();
    PostingInvoice invoice = findInvoice.execute(uow, new FindInvoiceOperation.Input(companyId,
        credit.creditedInvoiceId(), true)).filter(inv -> inv.kind() == InvoiceKind.INVOICE
            && inv.status() == InvoiceStatus.POSTED)
        .orElseThrow(() -> (ConflictException) new ConflictException("INVOICE_NOT_CREDITABLE", "Only a posted "
            + "invoice not credited in full can be credited").param("invoiceNo",
                String.valueOf(credit.creditedInvoiceId())));
    Map<Long, SalesRepository.CreditedLine> originals = loadCreditedLines.execute(uow,
        new LoadCreditedLinesOperation.Input(companyId, invoice.id()));
    Validation v = Validation.check();
    List<SalesRepository.CreditDraftLine> lines = new ArrayList<>();
    for (int i = 0; i < credit.lines().size(); i++) {
      SalesApi.CreditLine l = credit.lines().get(i);
      SalesRepository.CreditedLine o = originals.get(l.creditedLineId());
      if (o == null) {
        v.add(SalesInvoiceService.LINES + "[" + i + "]." + SalesInvoiceLine.CREDITED_LINE_ID.name(),
            "NOT_A_LINE_OF_THE_INVOICE", "the line credited isn't a line of the credited invoice");
        continue;
      }
      boolean price = l.amount() != null;
      BigDecimal unitPrice = !price ? o.unitPrice() : l.quantity() == null || l.quantity().signum() == 0
          ? l.amount() : l.amount().divide(l.quantity(), 4, RoundingMode.HALF_UP);
      lines.add(new SalesRepository.CreditDraftLine(i + 1, o.id(), o.productId(), o.description(),
          price && (l.quantity() == null || l.quantity().signum() == 0) ? BigDecimal.ONE : l.quantity(),
          o.unitOfMeasureId(), o.unitQuantity(), o.stockQuantity(), unitPrice, o.taxCategoryCode(),
          !price && l.returnToStock(), l.salesStaffId() != null ? l.salesStaffId() : o.salesStaffId(),
          price ? l.amount() : null));
    }
    v.throwIfInvalid();
    long id = insertCreditDraft.execute(uow, new InsertCreditDraftOperation.Input(companyId, invoice, credit.date(),
        credit.locationId(), credit.customerReference(), lines, clock.instant(), rc.userId()));
    return posted(post(uow, rc, id, null, Source.POS));
  }

  /**
   * SalesApi.quoteReturns: each ask priced by CreditPricing against what
   * remains of its line, asks of one invoice taken in order together.
   */
  List<SalesApi.ReturnQuote> quoteReturns(UnitOfWork uow, long companyId, List<SalesApi.ReturnAsk> asks) {
    Map<Long, Long> invoices = invoicesOfLines.execute(uow, new InvoicesOfLinesOperation.Input(companyId,
        asks.stream().map(SalesApi.ReturnAsk::invoiceLineId).distinct().toList()));
    Map<Long, List<Integer>> byInvoice = new LinkedHashMap<>();
    for (int k = 0; k < asks.size(); k++) {
      Long invoiceId = invoices.get(asks.get(k).invoiceLineId());
      if (invoiceId != null) {
        byInvoice.computeIfAbsent(invoiceId, x -> new ArrayList<>()).add(k);
      }
    }
    SalesApi.ReturnQuote[] out = new SalesApi.ReturnQuote[asks.size()];
    for (Map.Entry<Long, List<Integer>> e : byInvoice.entrySet()) {
      PostingInvoice inv = findInvoice.execute(uow, new FindInvoiceOperation.Input(companyId, e.getKey(), false))
          .orElse(null);
      if (inv == null || inv.kind() != InvoiceKind.INVOICE) {
        continue;
      }
      Currency currency = currencies.currency(uow, companyId, inv.currencyId()).orElseThrow();
      Map<Long, SalesRepository.CreditedLine> lines = loadCreditedLines.execute(uow,
          new LoadCreditedLinesOperation.Input(companyId, inv.id()));
      List<CreditPricing.Credit> credits = e.getValue().stream().map(k -> asks.get(k).isPrice()
          ? CreditPricing.Credit.priceDownTo(asks.get(k).invoiceLineId(), asks.get(k).toUnitPrice())
          : new CreditPricing.Credit(asks.get(k).invoiceLineId(), CreditKind.RETURN, asks.get(k).quantity(), null))
          .toList();
      List<CreditPricing.Priced> priced = CreditPricing.price(loadOriginals.execute(uow,
          new LoadCreditOriginalsOperation.Input(companyId, inv.id())), credits,
          currency.getDefaultFractionDigits());
      for (int j = 0; j < credits.size(); j++) {
        int k = e.getValue().get(j);
        SalesRepository.CreditedLine l = lines.get(asks.get(k).invoiceLineId());
        CreditPricing.Priced p = priced.get(j);
        Map<TaxKind, BigDecimal> taxes = new EnumMap<>(TaxKind.class);
        p.taxes().forEach(t -> taxes.merge(t.rate().kind(), t.tax(), BigDecimal::add));
        out[k] = new SalesApi.ReturnQuote(l.id(), inv.id(), inv.invoiceNo(), inv.status().name(), inv.customerId(),
            inv.invoiceDate(), l.productId(), l.description(), l.unitOfMeasureId(), l.unitQuantity(),
            l.stockQuantity(), l.taxCategoryCode(), l.salesStaffId(), l.quantity(), p.remainingUnits(),
            p.unitPrice(), p.amount(), taxes, p.taxTotal(), p.problem() == CreditPricing.Problem.EXCEEDS_SOLD);
      }
    }
    return java.util.Collections.unmodifiableList(java.util.Arrays.asList(out));
  }

  /**
   * GET /sales/posted-invoices/{id}/creditable-lines (sales.invoice.read,
   * §28.7): each line of a posted invoice with what a RETURN credit may
   * still take of it: its units left, and what all of them would credit,
   * amount and taxes (quoteReturns), so the back office picks a credit note
   * line's creditedLineId. 404 NOT_FOUND; 409 NOT_AN_INVOICE for a credit
   * note. Lines of free text or credited in full show 0.
   */
  public Map<String, Object> creditableLines(RequestContext rc, long invoiceId) {
    permissions.require(rc, READ_PERMISSION);
    return uowFactory.executeReadOnly(uow -> {
      long companyId = rc.companyId();
      PostingInvoice inv = findInvoice.execute(uow, new FindInvoiceOperation.Input(companyId, invoiceId, false))
          .orElseThrow(() -> new ResourceNotFoundException("NOT_FOUND", "postedSalesInvoice not found"));
      if (inv.kind() != InvoiceKind.INVOICE) {
        throw new ConflictException("NOT_AN_INVOICE", "A credit note's lines aren't credited");
      }
      List<SalesRepository.CreditedLine> lines = List.copyOf(loadCreditedLines.execute(uow,
          new LoadCreditedLinesOperation.Input(companyId, inv.id())).values());
      // what remains of each (an ask of 0), then what all of it credits
      List<SalesApi.ReturnQuote> remains = lines.isEmpty() ? List.of() : quoteReturns(uow, companyId,
          lines.stream().map(l -> new SalesApi.ReturnAsk(l.id(), BigDecimal.ZERO)).toList());
      List<SalesApi.ReturnQuote> quotes = new ArrayList<>(remains);
      List<Integer> left = new ArrayList<>();
      for (int i = 0; i < remains.size(); i++) {
        if (remains.get(i) != null && remains.get(i).remaining().signum() > 0) {
          left.add(i);
        }
      }
      if (!left.isEmpty()) {
        List<SalesApi.ReturnQuote> all = quoteReturns(uow, companyId, left.stream().map(i -> new SalesApi.ReturnAsk(
            lines.get(i).id(), remains.get(i).remaining())).toList());
        for (int k = 0; k < left.size(); k++) {
          quotes.set(left.get(k), all.get(k));
        }
      }
      List<Map<String, Object>> out = new ArrayList<>();
      for (int i = 0; i < lines.size(); i++) {
        SalesRepository.CreditedLine l = lines.get(i);
        SalesApi.ReturnQuote q = quotes.get(i);
        boolean some = q != null && q.amount() != null && q.remaining().signum() > 0;
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", l.id());
        row.put("lineNo", l.lineNo());
        row.put("productId", l.productId());
        row.put("description", l.description());
        row.put("quantity", l.quantity());
        row.put("lineAmount", l.lineAmount());
        row.put("remaining", q == null ? BigDecimal.ZERO : q.remaining());
        row.put("creditableAmount", some ? q.amount() : BigDecimal.ZERO);
        row.put("creditableTax", some ? q.taxAmount() : BigDecimal.ZERO);
        row.put("creditableTotal", some ? q.amount().add(q.taxAmount()) : BigDecimal.ZERO);
        out.add(row);
      }
      Map<String, Object> answer = new LinkedHashMap<>();
      answer.put("invoiceId", inv.id());
      answer.put("invoiceNo", inv.invoiceNo());
      answer.put("status", inv.status().name());
      answer.put("lines", out);
      return answer;
    });
  }

  /**
   * A back-office invoice goes on the customer's account (§33.15 step 7): a
   * customer without a credit limit has none (409 NO_CREDIT_ACCOUNT, param
   * customerNo), and one whose open balance plus {@code amount} (the
   * invoice's base total) is above their limit is over it (409
   * OVER_CREDIT_LIMIT, params customerNo, limit, balance, amount,
   * available), unless the user holds sales.invoice.overCreditLimit. The
   * customer is locked: two invoices of one customer are checked one after
   * the other.
   */
  private void checkCredit(UnitOfWork uow, RequestContext rc, CustomerInfo customer, Money amount) {
    SalesApi.CreditStanding standing = credit.check(uow, rc.companyId(), customer.id(), amount.amount())
        .orElseThrow();
    if (standing.ok() || permissions.has(rc, CustomerCreditService.OVER_LIMIT_PERMISSION)) {
      return;
    }
    if (standing.outcome() == SalesApi.CreditOutcome.NO_ACCOUNT) {
      throw (ConflictException) new ConflictException("NO_CREDIT_ACCOUNT", "Customer " + customer.customerNo()
          + " has no credit limit: they don't buy on account").param("customerNo", customer.customerNo());
    }
    Currency currency = amount.currency();
    throw (ConflictException) new ConflictException("OVER_CREDIT_LIMIT", "The invoice's "
        + amount.amount().toPlainString() + " takes customer " + customer.customerNo() + "'s balance of "
        + Money.of(standing.balance(), currency).rounded().amount().toPlainString() + " over their credit limit of "
        + Money.of(standing.limit(), currency).rounded().amount().toPlainString())
        .param("customerNo", customer.customerNo()).param("limit", Money.of(standing.limit(), currency).rounded())
        .param("balance", Money.of(standing.balance(), currency).rounded()).param("amount", amount)
        .param("available", Money.of(standing.available(), currency).rounded());
  }

  /** @param source whose posting it is: a POS sale's caller writes the register entry and checks the credit */
  private Outcome post(UnitOfWork uow, RequestContext rc, long invoiceId, Long expectedVersion, Source source) {
    boolean ownEntry = source.ownEntry();
    long companyId = rc.companyId();
    var loaded = loadInvoice.execute(uow, new LoadInvoiceForPostingOperation.Input(companyId, invoiceId))
        .orElseThrow(() -> findInvoice.execute(uow, new FindInvoiceOperation.Input(companyId, invoiceId, false))
            .isPresent()
                ? new ConflictException("ALREADY_POSTED", "The invoice is already posted")
                : new ResourceNotFoundException("NOT_FOUND", "salesInvoice not found"));
    PostingInvoice invoice = loaded.invoice();
    List<PostingLine> lines = new ArrayList<>(loaded.lines());
    if (invoice.status() != InvoiceStatus.DRAFT) {
      throw new ConflictException("ALREADY_POSTED", "The invoice is already posted");
    }
    if (expectedVersion != null && expectedVersion != invoice.version()) {
      throw new ConflictException("VERSION_CONFLICT", "salesInvoice was changed by someone else; reload and retry");
    }

    // 1. what a draft may lack and a posted invoice may not
    Optional<CustomerInfo> found = customers.customer(uow, companyId, invoice.customerId());
    Validation v = Validation.check();
    if (lines.isEmpty()) {
      v.add(SalesInvoiceService.LINES, "NO_LINES", "an invoice needs at least one line");
    }
    if (invoice.placeOfSupply() == null) {
      v.add(SalesInvoice.PLACE_OF_SUPPLY.name(), "PLACE_OF_SUPPLY_REQUIRED",
          "the place of supply is needed to calculate the taxes");
    }
    if (found.filter(CustomerInfo::isEnabled).isEmpty()) {
      String no = found.map(CustomerInfo::customerNo).orElse(String.valueOf(invoice.customerId()));
      v.add(SalesInvoice.CUSTOMER_ID.name(), "CUSTOMER_DISABLED", "customer " + no + " is disabled",
          Validation.params("customerNo", no));
    }
    boolean creditNote = invoice.kind() == InvoiceKind.CREDIT_NOTE;
    PostingInvoice credited = creditNote && invoice.creditedInvoiceId() != null
        ? credited(uow, companyId, invoice, v)
        : null;
    Set<TaxKind> exempt = exemption(uow, companyId, invoice, found.orElse(null), credited != null, v);
    // credited lines priced again under the invoice's lock: credit notes posted since the draft moved what remains
    SortedMap<Integer, CreditPricing.Priced> priced = credited == null ? new TreeMap<>()
        : priceCredits(uow, companyId, credited, lines, v);
    Map<Long, SalesRepository.CreditedAmount> creditedAmounts = new LinkedHashMap<>();
    for (Map.Entry<Integer, CreditPricing.Priced> e : priced.entrySet()) {
      PostingLine line = lines.get(e.getKey());
      if (line.creditKind() == CreditKind.RETURN) {
        creditedAmounts.put(line.id(), new SalesRepository.CreditedAmount(e.getValue().unitPrice(),
            e.getValue().amount()));
        lines.set(e.getKey(), line.withAmount(e.getValue().amount()));
      }
    }
    CommissionPostingService.Allocation allocation = commissions.allocate(uow, companyId, invoice, lines, v);
    v.throwIfInvalid();
    // a live, enabled customer from here on: a missing one was refused just above
    CustomerInfo customer = found.orElseThrow();

    // 2. the taxes, as they are on the invoice date (a gap is now an error, from TaxApi)
    Currency currency = currencies.currency(uow, companyId, invoice.currencyId())
        .orElseThrow(() -> new IllegalStateException("Invoice " + invoiceId + " has no live currency"));
    List<TaxLine> taxLines = new ArrayList<>();
    Money subtotal = Money.zero(currency);
    for (int i = 0; i < lines.size(); i++) {
      Money amount = Money.of(lines.get(i).lineAmount(), currency);
      subtotal = subtotal.plus(amount);
      if (!priced.containsKey(i)) {
        taxLines.add(new TaxLine(String.valueOf(i), amount, lines.get(i).taxCategoryCode()));
      }
    }
    // a credit note of an invoice is taxed as the invoice was: at its date; its credited lines keep the taxes of
    // the lines they credit, pro rata (§19's snapshots)
    TaxResult computed = taxLines.isEmpty() ? null : taxes.calculate(uow, companyId, new TaxRequest(credited != null
        ? credited.invoiceDate() : invoice.invoiceDate(), invoice.placeOfSupply(), currency, taxLines, exempt));
    TaxResult tax = priced.isEmpty() ? computed : Credits.combine(currency, computed, priced);
    Money total = subtotal.plus(tax.taxTotal());
    if (total.amount().signum() <= 0) {
      throw new ConflictException("TOTAL_NOT_POSITIVE", "An invoice's total must be above zero: credit with a "
          + "credit note instead");
    }
    if (credited != null && total.amount().compareTo(credited.total().subtract(credited.creditedTotal())) > 0) {
      BigDecimal remaining = credited.total().subtract(credited.creditedTotal());
      throw (ConflictException) new ConflictException("CREDIT_EXCEEDS_INVOICE", "The credit note's "
          + total.amount().toPlainString() + " is more than the " + remaining.toPlainString()
          + " that remains to credit on invoice " + credited.invoiceNo())
          .param("invoiceNo", credited.invoiceNo()).param("remaining", Money.of(remaining, currency));
    }
    Map<TaxKind, Money> byKind = new EnumMap<>(TaxKind.class);
    for (RateTotal r : tax.rates()) {
      byKind.merge(r.rate().kind(), r.tax(), Money::plus);
    }

    // 3. the accounts this invoice uses
    PostingSetup setup = loadSetup.execute(uow, companyId).orElse(null);
    Set<String> missing = new LinkedHashSet<>();
    Long receivables = setup == null ? null : setup.receivablesAccountId();
    if (receivables == null) {
      missing.add(SalesSetup.RECEIVABLES_ACCOUNT_ID.name());
    }
    Map<Long, Money> credits = new LinkedHashMap<>();
    Set<Long> revenueAccounts = new LinkedHashSet<>();
    Map<Long, ProductInfo> products = products(uow, companyId, lines);
    for (PostingLine line : lines) {
      ProductInfo p = line.productId() == null ? null : products.get(line.productId());
      Long account = setup == null ? null
          : p != null && setup.revenueByCategory().containsKey(p.productCategoryId())
              ? setup.revenueByCategory().get(p.productCategoryId())
              : setup.revenueAccountId();
      if (account == null) {
        missing.add(SalesSetup.REVENUE_ACCOUNT_ID.name());
      } else {
        credits.merge(account, Money.of(line.lineAmount(), currency), Money::plus);
        revenueAccounts.add(account);
      }
    }
    for (Map.Entry<TaxKind, Money> e : byKind.entrySet()) {
      if (e.getValue().amount().signum() == 0) {
        continue;
      }
      Long account = setup == null ? null : taxAccount(setup, e.getKey());
      if (account == null) {
        missing.add(taxAccountField(e.getKey()));
      } else {
        credits.merge(account, e.getValue(), Money::plus);
      }
    }
    if (!missing.isEmpty()) {
      throw (ConflictException) new ConflictException("SALES_SETUP_INCOMPLETE",
          "The sales setup lacks the accounts this invoice posts to: " + String.join(", ", missing))
          .param("missing", List.copyOf(missing));
    }
    // the stock (§30.8): what moves, checked, and its accounts, before any number is taken
    SalesStockService.Plan stockPlan = stock.plan(uow, companyId, invoice, lines, products, credited);

    // 4. the rate, the number (gapless: last before the entry), the entry
    // a credit note of an invoice converts at the invoice's rate: a full credit cancels it in receivables
    BigDecimal rate = credited != null ? credited.exchangeRate()
        : company.exchangeRate(uow, companyId, currency, invoice.invoiceDate());
    Currency base = company.baseCurrency(uow, companyId);
    Long customerOrderId = source.order() == null ? null : source.order().customerOrderId();
    if (ownEntry && !creditNote) {
      // a customer order's deposits pay it first (§33.15 step 9e): only the rest goes on the account
      Money owed = Money.of(total.amount().multiply(rate), base).rounded();
      if (customerOrderId != null) {
        owed = owed.minus(Money.of(openDeposits.execute(uow, new LoadOpenDepositsOperation.Input(companyId,
            customerOrderId)), base));
      }
      if (owed.amount().signum() > 0) {
        checkCredit(uow, rc, customer, owed);
      }
    }
    String documentType = creditNote ? CREDIT_NOTE_TYPE : DOCUMENT_TYPE;
    String invoiceNo = numbers.next(uow, NumberRequest.of(companyId, documentType));
    SalesStockService.Moved moved = stock.move(uow, rc, stockPlan, invoice.invoiceDate(), documentType, invoiceId,
        invoiceNo, source.order());
    String description = (creditNote ? "Credit note " : "Invoice ") + invoiceNo + " - " + customer.name();
    var journal = InvoiceJournal.build(new InvoiceJournal.Input(invoice.invoiceDate(),
        description.length() > 255 ? description.substring(0, 255) : description, documentType, invoiceId,
        invoiceNo, receivables, credits, base, rate, creditNote, moved.stockByAccount()));
    JournalEntryRef entry;
    try {
      entry = generalLedger.post(uow, rc, journal.entry());
    } catch (ValidationFailedException e) {
      // an account of the setup that no longer takes postings: not a field of the invoice
      List<String> problems = e.fieldErrors().stream().map(f -> f.code()).distinct().toList();
      throw (ConflictException) new ConflictException("JOURNAL_ENTRY_REFUSED",
          "The general ledger refused the invoice's entry (" + String.join(", ", problems)
              + "): check the sales setup's accounts").param("problems", problems);
    }

    // 5. the posting itself: the draft moves to the posted tables (§28.12), then what names its lines
    Instant now = clock.instant();
    Map<Long, BigDecimal> lineTaxes = new LinkedHashMap<>();
    List<LineTaxRow> snapshots = new ArrayList<>();
    for (LineTaxes lt : tax.lines()) {
      long lineId = lines.get(Integer.parseInt(lt.key())).id();
      lineTaxes.put(lineId, lt.taxTotal().amount());
      for (LineTax t : lt.taxes()) {
        snapshots.add(new LineTaxRow(lineId, t.rate().code(), t.rate().description(), t.rate().kind(),
            t.rate().percent(), t.rate().compound(), t.rate().recoverablePercent(), t.base().amount(),
            t.tax().amount(), t.recoverable().amount()));
      }
    }
    Money zero = Money.zero(currency);
    // the revenue in the base currency, as the entry has it (§23.15 D16): what statistics add up
    BigDecimal baseSubtotal = journal.byAccount().entrySet().stream()
        .filter(e -> revenueAccounts.contains(e.getKey())).map(e -> e.getValue().amount())
        .reduce(BigDecimal.ZERO, BigDecimal::add);
    markPosted.execute(uow, new MarkInvoicePostedOperation.Input(new Posted(invoiceId, companyId,
        invoice.version(), invoiceNo, rate, customer.name(), customer.addressLine1(), customer.addressLine2(),
        customer.city(), customer.provinceCode(), customer.postalCode(), customer.countryCode(), now, rc.userId(),
        entry.id(), subtotal.amount(), byKind.getOrDefault(TaxKind.GST, zero).amount(),
        byKind.getOrDefault(TaxKind.HST, zero).amount(), byKind.getOrDefault(TaxKind.QST, zero).amount(),
        byKind.getOrDefault(TaxKind.PST, zero).amount(), tax.taxTotal().amount(), total.amount(), baseSubtotal,
        journal.receivables().amount()), lineTaxes,
        snapshots, creditedAmounts, rc.requestId()));
    stock.record(uow, companyId, moved, entry.id());
    commissions.record(uow, companyId, invoice, lines, allocation, products, rate, base, now, rc.userId());
    if (credited != null) {
      applyCredit.execute(uow, new ApplyCreditOperation.Input(companyId, credited.id(), credited.creditedTotal(),
          credited.total(), total.amount(), invoiceNo, now, rc.userId(), rc.requestId()));
    }
    // the customer ledger (§33.6): owed in full, or a credit applied to the invoice it credits
    BigDecimal sign = creditNote ? BigDecimal.ONE.negate() : BigDecimal.ONE;
    Long creditedEntry = credited == null ? null : findLedgerEntry.execute(uow, new FindLedgerEntryOperation.Input(
        companyId, RegisterSourceType.SALES_INVOICE, credited.id(), LedgerEntryType.INVOICE)).orElse(null);
    long ledgerEntryId = recordLedgerEntry.execute(uow, new CustomerLedgerRepository.NewEntry(companyId,
        invoice.customerId(), invoice.invoiceDate(), creditNote ? null : invoice.dueDate(),
        creditNote ? LedgerEntryType.CREDIT_NOTE : LedgerEntryType.INVOICE,
        journal.receivables().amount().multiply(sign), null, RegisterSourceType.SALES_INVOICE, invoiceId, invoiceNo,
        null, creditedEntry, now, rc.userId()));
    // a customer order's deposits applied to it, the oldest first (§33.15 step 9e)
    BigDecimal depositApplied = customerOrderId == null || creditNote ? BigDecimal.ZERO
        : applyDeposits.execute(uow, new ApplyDepositsOperation.Input(companyId, customerOrderId, ledgerEntryId,
            journal.receivables().amount(), invoice.invoiceDate(), now, rc.userId()));
    Long siteId = siteOf(uow, companyId, invoice);
    SalesApi.RegisterAmounts amounts = amounts(invoice, creditNote, rate, base, baseSubtotal,
        journal.receivables().amount(), subtotal);
    if (depositApplied.signum() > 0) {
      amounts = new SalesApi.RegisterAmounts(amounts.gross(), amounts.discount(), amounts.net(), amounts.tax(),
          amounts.total(), amounts.depositTaken(), depositApplied, amounts.paid(), amounts.changeGiven(),
          amounts.cashRounding(), amounts.onAccount().subtract(depositApplied));
    }
    if (ownEntry) {
      recordRegisterEntry.execute(uow, new RecordRegisterEntryOperation.Input(companyId, new SalesApi.RegisterEntry(
          invoice.invoiceDate(), source.type(), source.order() == null ? invoiceId : source.order().orderId(),
          source.order() == null ? invoiceNo : source.order().orderNo(), invoice.customerId(), customerOrderId,
          source.order() == null ? null : source.order().customerOrderNo(), siteId, rc.userId(), amounts, List.of(
              new SalesApi.RegisterLink(creditNote ? RegisterLinkKind.CREDIT_NOTE : RegisterLinkKind.INVOICE,
                  invoiceId, invoiceNo),
              new SalesApi.RegisterLink(RegisterLinkKind.GL_ENTRY, entry.id(), entry.entryNo()),
              new SalesApi.RegisterLink(RegisterLinkKind.CUSTOMER_LEDGER_ENTRY, ledgerEntryId, invoiceNo))),
          now, rc.userId()));
    }
    eventBus.publish(uow, new SalesInvoicePosted(companyId, rc.userId(), invoiceId, invoice.kind().name(), invoiceNo,
        invoice.customerId(), invoice.creditedInvoiceId(), invoice.invoiceDate(), invoice.dueDate(),
        currency.getCurrencyCode(), total.amount(), rate, journal.receivables().amount(), entry.id()));
    return new Outcome(invoiceId, invoiceNo, total.amount(), entry, receivables, ledgerEntryId, siteId, amounts,
        invoice.customerId(), lines.stream().map(PostingLine::id).toList(), depositApplied);
  }

  /**
   * The credit note's lines that credit lines of {@code credited}, priced
   * from what remains of them (CreditPricing, §28.7), by index: a RETURN of
   * its units, a PRICE credit at its amount as saved. More than remains is
   * 422 lines[i].quantity CREDIT_EXCEEDS_SOLD or lines[i].unitPrice
   * CREDIT_EXCEEDS_LINE (params remaining, lineNo), added to {@code v}. A
   * line naming a line of another invoice is left to the stock plan's
   * refusal.
   */
  private SortedMap<Integer, CreditPricing.Priced> priceCredits(UnitOfWork uow, long companyId,
      PostingInvoice credited, List<PostingLine> lines, Validation v) {
    SortedMap<Integer, CreditPricing.Priced> out = new TreeMap<>();
    if (lines.stream().noneMatch(l -> l.creditedLineId() != null)) {
      return out;
    }
    Map<Long, CreditPricing.Original> originals = loadOriginals.execute(uow,
        new LoadCreditOriginalsOperation.Input(companyId, credited.id()));
    Map<Long, Long> lineNos = new HashMap<>();
    loadCreditedLines.execute(uow, new LoadCreditedLinesOperation.Input(companyId, credited.id()))
        .forEach((id, l) -> lineNos.put(id, l.lineNo()));
    List<Integer> order = new ArrayList<>();
    List<CreditPricing.Credit> asks = new ArrayList<>();
    for (int i = 0; i < lines.size(); i++) {
      PostingLine l = lines.get(i);
      if (l.creditedLineId() == null || !originals.containsKey(l.creditedLineId())) {
        continue;
      }
      CreditKind kind = l.creditKind() == null ? CreditKind.RETURN : l.creditKind();
      order.add(i);
      asks.add(new CreditPricing.Credit(l.creditedLineId(), kind, l.quantity(), l.lineAmount()));
    }
    Currency currency = currencies.currency(uow, companyId, credited.currencyId()).orElseThrow();
    List<CreditPricing.Priced> priced = CreditPricing.price(originals, asks, currency.getDefaultFractionDigits());
    for (int k = 0; k < order.size(); k++) {
      int i = order.get(k);
      CreditPricing.Priced p = priced.get(k);
      out.put(i, p);
      long lineNo = lineNos.getOrDefault(asks.get(k).lineId(), 0L);
      if (p.problem() == CreditPricing.Problem.EXCEEDS_SOLD) {
        v.add(SalesInvoiceService.LINES + "[" + i + "]." + SalesInvoiceLine.QUANTITY.name(), "CREDIT_EXCEEDS_SOLD",
            "only " + p.remainingUnits().stripTrailingZeros().toPlainString() + " remain to credit on line "
                + lineNo, Validation.params("remaining", p.remainingUnits(), "lineNo", lineNo));
      } else if (p.problem() == CreditPricing.Problem.EXCEEDS_LINE) {
        v.add(SalesInvoiceService.LINES + "[" + i + "]." + SalesInvoiceLine.UNIT_PRICE.name(),
            "CREDIT_EXCEEDS_LINE", "only " + p.remainingAmount().toPlainString() + " remain to credit on line "
                + lineNo, Validation.params("remaining", Money.of(p.remainingAmount(), currency), "lineNo", lineNo));
      }
    }
    return out;
  }

  /**
   * The posting's amounts for the sales register (§28.12), in the base
   * currency as the entry has them, the whole total on account; a credit
   * note's below zero.
   */
  private static SalesApi.RegisterAmounts amounts(PostingInvoice invoice, boolean creditNote, BigDecimal rate,
      Currency base, BigDecimal baseSubtotal, BigDecimal baseTotal, Money subtotal) {
    BigDecimal sign = creditNote ? BigDecimal.ONE.negate() : BigDecimal.ONE;
    BigDecimal discount = Money.of(invoice.discountTotal().multiply(rate), base).rounded().amount();
    BigDecimal gross = Money.of(subtotal.amount().add(invoice.discountTotal()).multiply(rate), base).rounded()
        .amount();
    return SalesApi.RegisterAmounts.onAccount(gross.multiply(sign), discount.multiply(sign),
        baseSubtotal.multiply(sign), baseTotal.subtract(baseSubtotal).multiply(sign), baseTotal.multiply(sign));
  }

  /** Where the sale was made: its location's site; null when it names none. */
  private Long siteOf(UnitOfWork uow, long companyId, PostingInvoice invoice) {
    return invoice.locationId() == null ? null
        : Optional.ofNullable(inventory.locations(uow, companyId, List.of(invoice.locationId()))
            .get(invoice.locationId())).map(InventoryApi.LocationInfo::siteId).orElse(null);
  }

  /**
   * The invoice a credit note credits, locked until the transaction ends: a
   * posted invoice (409 INVOICE_NOT_CREDITABLE otherwise) of the note's
   * customer, currency and place (422 otherwise, added to {@code v}).
   */
  private PostingInvoice credited(UnitOfWork uow, long companyId, PostingInvoice note, Validation v) {
    PostingInvoice inv = findInvoice.execute(uow, new FindInvoiceOperation.Input(companyId,
        note.creditedInvoiceId(), true)).orElse(null);
    if (inv == null || inv.kind() != InvoiceKind.INVOICE || inv.status() != InvoiceStatus.POSTED) {
      String no = inv == null || inv.invoiceNo() == null ? String.valueOf(note.creditedInvoiceId()) : inv.invoiceNo();
      throw (ConflictException) new ConflictException("INVOICE_NOT_CREDITABLE", "Only a posted invoice not "
          + "credited in full can be credited").param("invoiceNo", no);
    }
    if (inv.customerId() != note.customerId()) {
      v.add(SalesInvoice.CUSTOMER_ID.name(), "CREDIT_CUSTOMER_MISMATCH", "invoice " + inv.invoiceNo()
          + " is another customer's", Validation.params("invoiceNo", inv.invoiceNo()));
    }
    if (inv.currencyId() != note.currencyId()) {
      v.add(SalesInvoice.CURRENCY_ID.name(), "CREDIT_CURRENCY_MISMATCH", "invoice " + inv.invoiceNo()
          + " is in another currency", Validation.params("invoiceNo", inv.invoiceNo()));
    }
    if (inv.placeOfSupply() != null && !inv.placeOfSupply().equals(note.placeOfSupply())) {
      v.add(SalesInvoice.PLACE_OF_SUPPLY.name(), "CREDIT_PLACE_MISMATCH", "invoice " + inv.invoiceNo()
          + " was supplied in " + inv.placeOfSupply(), Validation.params("invoiceNo", inv.invoiceNo(),
              "placeOfSupply", inv.placeOfSupply()));
    }
    if (!Objects.equals(inv.taxExemptionCode(), note.taxExemptionCode())) {
      v.add(SalesInvoice.TAX_EXEMPTION_CODE.name(), "CREDIT_EXEMPTION_MISMATCH", "invoice " + inv.invoiceNo()
          + " was taxed with another exemption", Validation.params("invoiceNo", inv.invoiceNo()));
    }
    return inv;
  }

  /**
   * The kinds of tax the document's exemption takes off (§19.7), its
   * problems added to {@code v}: a type that doesn't exist; for a document
   * crediting no invoice, a disabled type, a missing number the type
   * requires, the customer's own exemption expired on the document's date.
   * A credit note of an invoice keeps the invoice's exemption as it was
   * (credited() checks they match).
   */
  private Set<TaxKind> exemption(UnitOfWork uow, long companyId, PostingInvoice invoice, CustomerInfo customer,
      boolean creditsAnInvoice, Validation v) {
    String code = invoice.taxExemptionCode();
    if (code == null) {
      return Set.of();
    }
    String field = SalesInvoice.TAX_EXEMPTION_CODE.name();
    Optional<TaxApi.Exemption> found = taxes.exemption(uow, companyId, code);
    if (found.isEmpty()) {
      v.add(field, "UNKNOWN_TAX_EXEMPTION", "no tax exemption type " + code, Validation.params("code", code));
      return Set.of();
    }
    if (!creditsAnInvoice) {
      if (!found.get().enabled()) {
        v.add(field, "TAX_EXEMPTION_DISABLED", "tax exemption " + code + " is disabled",
            Validation.params("code", code));
      }
      if (found.get().numberRequired()
          && (invoice.taxExemptionNumber() == null || invoice.taxExemptionNumber().isBlank())) {
        v.add(SalesInvoice.TAX_EXEMPTION_NUMBER.name(), "REQUIRED", "tax exemption " + code
            + " needs its certificate number");
      }
      CustomersApi.TaxExemptionOnFile onFile = customer == null ? null : customer.taxExemption();
      if (onFile != null && code.equals(onFile.code())
          && Objects.equals(onFile.number(), invoice.taxExemptionNumber()) && onFile.expires() != null
          && onFile.expires().isBefore(invoice.invoiceDate())) {
        v.add(field, "TAX_EXEMPTION_EXPIRED", "the customer's tax exemption expired on " + onFile.expires(),
            Validation.params("expires", onFile.expires()));
      }
    }
    return found.get().kinds();
  }

  private Map<Long, ProductInfo> products(UnitOfWork uow, long companyId, List<PostingLine> lines) {
    Set<Long> ids = new LinkedHashSet<>();
    lines.stream().map(PostingLine::productId).filter(id -> id != null).forEach(ids::add);
    return ids.isEmpty() ? Map.of() : items.products(uow, companyId, ids);
  }

  private static Long taxAccount(PostingSetup s, TaxKind kind) {
    return switch (kind) {
      case GST -> s.gstAccountId();
      case HST -> s.hstAccountId();
      case QST -> s.qstAccountId();
      case PST -> s.pstAccountId();
    };
  }

  private static String taxAccountField(TaxKind kind) {
    return switch (kind) {
      case GST -> SalesSetup.GST_ACCOUNT_ID.name();
      case HST -> SalesSetup.HST_ACCOUNT_ID.name();
      case QST -> SalesSetup.QST_ACCOUNT_ID.name();
      case PST -> SalesSetup.PST_ACCOUNT_ID.name();
    };
  }
}
