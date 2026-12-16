package com.lesconstructionssapete.stempyerpserver.modules.sales;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Currency;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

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
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.InsertSaleDraftOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.RecordLedgerEntryOperation;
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

  SalesPostingService(UnitOfWorkFactory uowFactory, PermissionChecker permissions, CustomersApi customers,
      ItemsApi items, TaxApi taxes, CompanyApi company, CurrencyResolver currencies, GeneralLedgerApi generalLedger,
      DocumentNumbers numbers, EventBus eventBus, Clock clock, LoadInvoiceForPostingOperation loadInvoice,
      LoadPostingSetupOperation loadSetup, MarkInvoicePostedOperation markPosted, FindInvoiceOperation findInvoice,
      ApplyCreditOperation applyCredit, CommissionPostingService commissions, SalesStockService stock,
      InventoryApi inventory, RecordRegisterEntryOperation recordRegisterEntry,
      RecordLedgerEntryOperation recordLedgerEntry, FindLedgerEntryOperation findLedgerEntry,
      InsertSaleDraftOperation insertSaleDraft) {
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
  }

  /**
   * What a posting wrote, for SalesApi.postSale's caller. Amounts of
   * {@code amounts} in the base currency, signed as the sale.
   */
  record Outcome(long invoiceId, String invoiceNo, BigDecimal total, JournalEntryRef entry, long receivablesAccountId,
      long ledgerEntryId, Long siteId, SalesApi.RegisterAmounts amounts) {
  }

  /**
   * @param expectedVersion the version the caller last read; null to post
   *                        the invoice as it stands
   */
  public void post(RequestContext rc, long invoiceId, Long expectedVersion) {
    permissions.require(rc, POST_PERMISSION);
    uowFactory.execute(uow -> post(uow, rc, invoiceId, expectedVersion, true));
  }

  /**
   * SalesApi.postSale (§28.12): the sale written as a draft in the caller's
   * transaction, then posted as any draft, without a register entry of its
   * own. No other transaction ever sees the draft.
   */
  SalesApi.PostedSale postSale(UnitOfWork uow, RequestContext rc, SalesApi.Sale sale) {
    Instant now = clock.instant();
    List<SalesRepository.SaleDraftLine> lines = new ArrayList<>();
    for (int i = 0; i < sale.lines().size(); i++) {
      SalesApi.SaleLine l = sale.lines().get(i);
      lines.add(new SalesRepository.SaleDraftLine(i + 1, l.productId(), l.description(), l.quantity(),
          l.unitOfMeasureId(), l.unitQuantity(), l.stockQuantity(), l.listPrice(), l.unitPrice(),
          l.priceOverrideReasonCode(), l.discountPercent(), l.discountAmount(), l.discountReasonCode(),
          l.orderDiscountAmount(), l.taxCategoryCode(), l.lineAmount(), l.taxAmount(), l.salesStaffId()));
    }
    long id = insertSaleDraft.execute(uow, new InsertSaleDraftOperation.Input(new SalesRepository.SaleDraft(
        rc.companyId(), sale.customerId(), sale.currencyId(), sale.date(), sale.placeOfSupply(), sale.locationId(),
        sale.customerReference(), sale.salesStaffId(), sale.discountPercent(), sale.discountAmount(),
        sale.discountReasonCode(), sale.lineDiscountTotal(), sale.orderDiscountTotal(), sale.subtotal(),
        sale.taxTotal(), sale.total(), now, rc.userId()), lines));
    Outcome o = post(uow, rc, id, null, false);
    return new SalesApi.PostedSale(o.invoiceId(), o.invoiceNo(), o.total(), o.entry().id(), o.entry().entryNo(),
        o.receivablesAccountId(), o.ledgerEntryId(), o.siteId(), o.amounts());
  }

  /** @param ownEntry write the posting's own register entry: false for a POS sale, whose caller writes one */
  private Outcome post(UnitOfWork uow, RequestContext rc, long invoiceId, Long expectedVersion, boolean ownEntry) {
    long companyId = rc.companyId();
    var loaded = loadInvoice.execute(uow, new LoadInvoiceForPostingOperation.Input(companyId, invoiceId))
        .orElseThrow(() -> findInvoice.execute(uow, new FindInvoiceOperation.Input(companyId, invoiceId, false))
            .isPresent()
                ? new ConflictException("ALREADY_POSTED", "The invoice is already posted")
                : new ResourceNotFoundException("NOT_FOUND", "salesInvoice not found"));
    PostingInvoice invoice = loaded.invoice();
    List<PostingLine> lines = loaded.lines();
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
      taxLines.add(new TaxLine(String.valueOf(i), amount, lines.get(i).taxCategoryCode()));
    }
    // a credit note of an invoice is taxed as the invoice was: at its date
    TaxResult tax = taxes.calculate(uow, companyId, new TaxRequest(credited != null ? credited.invoiceDate()
        : invoice.invoiceDate(), invoice.placeOfSupply(), currency, taxLines));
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
    String documentType = creditNote ? CREDIT_NOTE_TYPE : DOCUMENT_TYPE;
    String invoiceNo = numbers.next(uow, NumberRequest.of(companyId, documentType));
    SalesStockService.Moved moved = stock.move(uow, rc, stockPlan, invoice.invoiceDate(), documentType, invoiceId,
        invoiceNo);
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
        snapshots, rc.requestId()));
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
        invoice.customerId(), invoice.invoiceDate(), creditNote ? LedgerEntryType.CREDIT_NOTE : LedgerEntryType.INVOICE,
        journal.receivables().amount().multiply(sign), null, RegisterSourceType.SALES_INVOICE, invoiceId, invoiceNo,
        null, creditedEntry, now, rc.userId()));
    Long siteId = siteOf(uow, companyId, invoice);
    SalesApi.RegisterAmounts amounts = amounts(invoice, creditNote, rate, base, baseSubtotal,
        journal.receivables().amount(), subtotal);
    if (ownEntry) {
      recordRegisterEntry.execute(uow, new RecordRegisterEntryOperation.Input(companyId, new SalesApi.RegisterEntry(
          invoice.invoiceDate(), RegisterSourceType.SALES_INVOICE, invoiceId, invoiceNo, invoice.customerId(), null,
          null, siteId, rc.userId(), amounts, List.of(
              new SalesApi.RegisterLink(creditNote ? RegisterLinkKind.CREDIT_NOTE : RegisterLinkKind.INVOICE,
                  invoiceId, invoiceNo),
              new SalesApi.RegisterLink(RegisterLinkKind.GL_ENTRY, entry.id(), entry.entryNo()),
              new SalesApi.RegisterLink(RegisterLinkKind.CUSTOMER_LEDGER_ENTRY, ledgerEntryId, invoiceNo))),
          now, rc.userId()));
    }
    eventBus.publish(uow, new SalesInvoicePosted(companyId, rc.userId(), invoiceId, invoice.kind().name(), invoiceNo,
        invoice.customerId(), invoice.creditedInvoiceId(), invoice.invoiceDate(), invoice.dueDate(),
        currency.getCurrencyCode(), total.amount(), rate, journal.receivables().amount(), entry.id()));
    return new Outcome(invoiceId, invoiceNo, total.amount(), entry, receivables, ledgerEntryId, siteId, amounts);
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
    return inv;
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
