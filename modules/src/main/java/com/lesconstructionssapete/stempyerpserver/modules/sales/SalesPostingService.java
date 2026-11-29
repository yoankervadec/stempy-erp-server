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
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.customers.CustomersApi;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.customers.CustomersApi.CustomerInfo;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemsApi;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemsApi.ProductInfo;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesRepository.LineTaxRow;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesRepository.Posted;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesRepository.PostingInvoice;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesRepository.PostingLine;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesRepository.PostingSetup;
import com.lesconstructionssapete.stempyerpserver.modules.sales.events.SalesInvoicePosted;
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
 * its gapless number, post the base-currency journal entry, then write the
 * posting (number, rate, bill-to copy, tax snapshots), audit it and publish
 * SalesInvoicePosted. Anything refused rolls back everything, the number
 * included.
 */
public class SalesPostingService {

  public static final String DOCUMENT_TYPE = "sales.invoice";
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

  public SalesPostingService(UnitOfWorkFactory uowFactory, PermissionChecker permissions, CustomersApi customers,
      ItemsApi items, TaxApi taxes, CompanyApi company, CurrencyResolver currencies, GeneralLedgerApi generalLedger,
      DocumentNumbers numbers, EventBus eventBus, Clock clock, LoadInvoiceForPostingOperation loadInvoice,
      LoadPostingSetupOperation loadSetup, MarkInvoicePostedOperation markPosted) {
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
  }

  /**
   * @param expectedVersion the version the caller last read; null to post
   *                        the invoice as it stands
   */
  public void post(RequestContext rc, long invoiceId, Long expectedVersion) {
    permissions.require(rc, POST_PERMISSION);
    uowFactory.execute(uow -> {
      post(uow, rc, invoiceId, expectedVersion);
      return null;
    });
  }

  private void post(UnitOfWork uow, RequestContext rc, long invoiceId, Long expectedVersion) {
    long companyId = rc.companyId();
    var loaded = loadInvoice.execute(uow, new LoadInvoiceForPostingOperation.Input(companyId, invoiceId))
        .orElseThrow(() -> new ResourceNotFoundException("NOT_FOUND", "salesInvoice not found"));
    PostingInvoice invoice = loaded.invoice();
    List<PostingLine> lines = loaded.lines();
    if (invoice.status() == InvoiceStatus.POSTED) {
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
    v.throwIfInvalid();
    // a live, enabled customer from here on: a missing one was refused just above
    CustomerInfo customer = found.orElseThrow();

    // 2. the taxes, as they are on the invoice date (a gap is now an error, from TaxApi)
    Currency currency = currencies.currency(uow, invoice.currencyId())
        .orElseThrow(() -> new IllegalStateException("Invoice " + invoiceId + " has no live currency"));
    List<TaxLine> taxLines = new ArrayList<>();
    Money subtotal = Money.zero(currency);
    for (int i = 0; i < lines.size(); i++) {
      Money amount = Money.of(lines.get(i).lineAmount(), currency);
      subtotal = subtotal.plus(amount);
      taxLines.add(new TaxLine(String.valueOf(i), amount, lines.get(i).taxCategoryCode()));
    }
    TaxResult tax = taxes.calculate(uow, new TaxRequest(invoice.invoiceDate(), invoice.placeOfSupply(), currency,
        taxLines));
    Money total = subtotal.plus(tax.taxTotal());
    if (total.amount().signum() <= 0) {
      throw new ConflictException("TOTAL_NOT_POSITIVE", "An invoice's total must be above zero: credit with a "
          + "credit note instead");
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

    // 4. the rate, the number (gapless: last before the entry), the entry
    BigDecimal rate = company.exchangeRate(uow, companyId, currency, invoice.invoiceDate());
    Currency base = company.baseCurrency(uow, companyId);
    String invoiceNo = numbers.next(uow, NumberRequest.of(companyId, DOCUMENT_TYPE));
    String description = "Invoice " + invoiceNo + " - " + customer.name();
    var journal = InvoiceJournal.build(new InvoiceJournal.Input(invoice.invoiceDate(),
        description.length() > 255 ? description.substring(0, 255) : description, DOCUMENT_TYPE, invoiceId,
        invoiceNo, receivables, credits, base, rate));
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

    // 5. the posting itself
    Instant now = clock.instant();
    Map<Long, BigDecimal> lineTaxes = new LinkedHashMap<>();
    List<LineTaxRow> snapshots = new ArrayList<>();
    for (LineTaxes lt : tax.lines()) {
      long lineId = lines.get(Integer.parseInt(lt.key())).id();
      lineTaxes.put(lineId, lt.taxTotal().amount());
      for (LineTax t : lt.taxes()) {
        snapshots.add(new LineTaxRow(lineId, t.rate().code(), t.rate().description(), t.rate().kind().name(),
            t.rate().percent(), t.rate().compound(), t.rate().recoverablePercent(), t.base().amount(),
            t.tax().amount(), t.recoverable().amount()));
      }
    }
    Money zero = Money.zero(currency);
    markPosted.execute(uow, new MarkInvoicePostedOperation.Input(new Posted(invoiceId, companyId,
        invoice.version(), invoiceNo, rate, customer.name(), customer.addressLine1(), customer.addressLine2(),
        customer.city(), customer.provinceCode(), customer.postalCode(), customer.countryCode(), now, rc.userId(),
        entry.id(), subtotal.amount(), byKind.getOrDefault(TaxKind.GST, zero).amount(),
        byKind.getOrDefault(TaxKind.HST, zero).amount(), byKind.getOrDefault(TaxKind.QST, zero).amount(),
        byKind.getOrDefault(TaxKind.PST, zero).amount(), tax.taxTotal().amount(), total.amount()), lineTaxes,
        snapshots, rc.requestId()));
    eventBus.publish(uow, new SalesInvoicePosted(companyId, invoiceId, invoiceNo, invoice.customerId(),
        invoice.invoiceDate(), invoice.dueDate(), currency.getCurrencyCode(), total.amount(), rate,
        journal.receivables().amount(), entry.id()));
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
