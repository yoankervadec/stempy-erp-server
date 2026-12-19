package com.lesconstructionssapete.stempyerpserver.modules.sales;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.modules.company.CompanyApi;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.customers.CustomersApi;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.customers.CustomersApi.CustomerInfo;
import com.lesconstructionssapete.stempyerpserver.modules.sales.CustomerLedgerRepository.OpenAt;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.FindCompanyLanguageOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.LoadBalancesAtOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.LoadOpenAtOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.LoadStatementOperation;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWorkFactory;
import com.lesconstructionssapete.stempyerpserver.platform.error.ResourceNotFoundException;
import com.lesconstructionssapete.stempyerpserver.platform.error.ValidationFailedException;
import com.lesconstructionssapete.stempyerpserver.platform.i18n.LabelKeys;
import com.lesconstructionssapete.stempyerpserver.platform.i18n.Language;
import com.lesconstructionssapete.stempyerpserver.platform.i18n.Messages;
import com.lesconstructionssapete.stempyerpserver.platform.pdf.CompanyHeaders;
import com.lesconstructionssapete.stempyerpserver.platform.pdf.PdfFormats;
import com.lesconstructionssapete.stempyerpserver.platform.pdf.PdfPages;
import com.lesconstructionssapete.stempyerpserver.platform.security.PermissionChecker;
import com.lesconstructionssapete.stempyerpserver.platform.web.DocumentPrint;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;

/**
 * Customer statements and the ageing (docs/ARCHITECTURE.md §33.15 step 7b2),
 * in the base currency, read from the customer ledger (§33.6).
 *
 * <ul>
 * <li><b>The statement</b>: a customer's activity for a period: the opening
 * balance, each entry dated in it with the balance after it (a reversed
 * payment and its reversal both), the closing balance, and the ageing of what
 * is open at the period's end. As JSON (the report salesCustomerStatement)
 * and as a PDF in the customer's language.</li>
 * <li><b>The ageing</b>: what each customer had open at the end of a day, by
 * due date in fixed buckets (Ageing). Rebuilt from the entries and the
 * applications in force that day, not today's open amounts, so an ageing at
 * a month's end keeps its figures and its total is the receivables' balance
 * that day.</li>
 * </ul>
 *
 * Reading the customer ledger is enough to see both: they show nothing its
 * entries don't.
 */
public class CustomerStatementService {

  /** Both read the customer ledger. */
  public static final String READ = CustomerCreditService.READ;

  /** The statement's data, before it is shown in a language. */
  record Data(CustomerInfo customer, Language customerLanguage, LocalDate from, LocalDate to, String currency,
      BigDecimal opening, List<StatementLines.Line> lines, Ageing.Buckets ageing) {

    BigDecimal closing() {
      return StatementLines.closing(opening, lines);
    }
  }

  /**
   * salesCustomerStatement.
   *
   * @param language    the customer's: what their PDF prints in
   * @param description the entry's kind and document ("Facture INV-000123"), in the caller's language
   */
  public record Statement(long customerId, String customerNo, String customerName, String language, LocalDate from,
      LocalDate to, String currency, BigDecimal opening, BigDecimal closing, List<Line> lines, Totals totals,
      Ageing.Buckets ageing) {
  }

  public record Line(long entryId, LocalDate entryDate, LedgerEntryType entryType, String sourceNo,
      String description, LocalDate dueDate, BigDecimal charge, BigDecimal credit, BigDecimal balance) {
  }

  public record Totals(BigDecimal charges, BigDecimal credits) {
  }

  /** salesAgeing: one row per customer with something open that day. */
  public record AgeingReport(LocalDate asOf, String currency, List<AgeingRow> rows, Ageing.Buckets totals) {
  }

  public record AgeingRow(long customerId, String customerNo, String customerName, Ageing.Buckets buckets) {
  }

  private final UnitOfWorkFactory uowFactory;
  private final PermissionChecker permissions;
  private final CustomersApi customers;
  private final CompanyApi company;
  private final Messages messages;
  private final LoadStatementOperation loadStatement;
  private final LoadOpenAtOperation loadOpenAt;
  private final LoadBalancesAtOperation loadBalancesAt;
  private final FindCompanyLanguageOperation findCompanyLanguage;

  public CustomerStatementService(UnitOfWorkFactory uowFactory, PermissionChecker permissions,
      CustomersApi customers, CompanyApi company, Messages messages, LoadStatementOperation loadStatement,
      LoadOpenAtOperation loadOpenAt, LoadBalancesAtOperation loadBalancesAt,
      FindCompanyLanguageOperation findCompanyLanguage) {
    this.uowFactory = uowFactory;
    this.permissions = permissions;
    this.customers = customers;
    this.company = company;
    this.messages = messages;
    this.loadStatement = loadStatement;
    this.loadOpenAt = loadOpenAt;
    this.loadBalancesAt = loadBalancesAt;
    this.findCompanyLanguage = findCompanyLanguage;
  }

  /** 403 unless the caller reads the customer ledger: a route checks it before reading its parameters. */
  public void requireRead(RequestContext rc) {
    permissions.require(rc, READ);
  }

  // ---- the statement ----

  /**
   * GET /sales/reports/customer-statement?customerId&from&to: {@code to} the
   * work date when left out, {@code from} the first of its month. 404 for no
   * live customer; 422 BEFORE_FROM.
   */
  public Statement statement(RequestContext rc, long customerId, LocalDate from, LocalDate to) {
    permissions.require(rc, READ);
    Data d = uowFactory.executeReadOnly(uow -> data(uow, rc, customerId, from, to));
    return view(d, rc.language());
  }

  /** The period: {@code to} the work date when null, {@code from} the first of {@code to}'s month when null. */
  static LocalDate[] period(RequestContext rc, LocalDate from, LocalDate to) {
    LocalDate end = to != null ? to : rc.workDate();
    LocalDate start = from != null ? from : end.withDayOfMonth(1);
    if (end.isBefore(start)) {
      throw ValidationFailedException.field("to", "BEFORE_FROM", "must be on or after from");
    }
    return new LocalDate[] { start, end };
  }

  /** One customer's statement data, in the caller's transaction; 404 for no live customer. */
  Data data(UnitOfWork uow, RequestContext rc, long customerId, LocalDate from, LocalDate to) {
    CustomerInfo c = customers.customer(uow, rc.companyId(), customerId)
        .orElseThrow(() -> new ResourceNotFoundException("NOT_FOUND", "customer not found"));
    return data(uow, rc, c, companyLanguage(uow, rc.companyId()), from, to);
  }

  private Data data(UnitOfWork uow, RequestContext rc, CustomerInfo c, Language companyLanguage, LocalDate from,
      LocalDate to) {
    LocalDate[] period = period(rc, from, to);
    long companyId = rc.companyId();
    var activity = loadStatement.execute(uow, new LoadStatementOperation.Input(companyId, c.id(), period[0],
        period[1]));
    List<StatementLines.Line> lines = StatementLines.of(activity.opening(), activity.entries());
    Ageing.Buckets ageing = Ageing.of(openAt(uow, rc, c.id(), period[1]).stream()
        .map(o -> new Ageing.Open(o.dueDate(), o.open())).toList(), period[1]);
    Language language = Language.fromCode(c.language()).orElse(companyLanguage);
    return new Data(c, language, period[0], period[1], company.baseCurrency(uow, companyId).getCurrencyCode(),
        activity.opening(), lines, ageing);
  }

  private Statement view(Data d, Language language) {
    List<Line> lines = new ArrayList<>();
    BigDecimal charges = BigDecimal.ZERO;
    BigDecimal credits = BigDecimal.ZERO;
    for (StatementLines.Line l : d.lines()) {
      lines.add(new Line(l.entryId(), l.entryDate(), l.entryType(), l.sourceNo(),
          describe(language, l.entryType(), l.sourceNo()), l.dueDate(), l.charge(), l.credit(), l.balance()));
      charges = l.charge() != null ? charges.add(l.charge()) : charges;
      credits = l.credit() != null ? credits.add(l.credit()) : credits;
    }
    return new Statement(d.customer().id(), d.customer().customerNo(), d.customer().name(),
        d.customerLanguage().code(), d.from(), d.to(), d.currency(), d.opening(), d.closing(), lines,
        new Totals(charges, credits), d.ageing());
  }

  /** "Facture INV-000123": the entry's kind, then its document's number. */
  private String describe(Language language, LedgerEntryType type, String sourceNo) {
    String kind = messages.label(language, type.name(), "enum.LedgerEntryType." + type.name());
    return sourceNo == null || sourceNo.isBlank() ? kind : kind + " " + sourceNo;
  }

  /**
   * The customers whose statement "every customer with a balance" prints:
   * those whose balance at the end of {@code to} isn't zero, by customer
   * number, from {@code offset}, at most {@code max}; {@code more} says
   * whether others follow.
   */
  public record Selection(List<Long> customerIds, boolean more) {
  }

  public Selection withBalance(RequestContext rc, LocalDate to, int offset, int max) {
    permissions.require(rc, READ);
    LocalDate end = to != null ? to : rc.workDate();
    return uowFactory.executeReadOnly(uow -> {
      Map<Long, BigDecimal> balances = loadBalancesAt.execute(uow, new LoadBalancesAtOperation.Input(
          rc.companyId(), end));
      List<CustomerInfo> sorted = new ArrayList<>(customers.customers(uow, rc.companyId(), balances.keySet())
          .values());
      sorted.sort(BY_NUMBER);
      List<Long> page = sorted.stream().skip(offset).limit(max).map(CustomerInfo::id).toList();
      return new Selection(page, sorted.size() > offset + page.size());
    });
  }

  private static final Comparator<CustomerInfo> BY_NUMBER = Comparator
      .comparing(CustomerInfo::customerNo, Comparator.nullsLast(Comparator.naturalOrder()))
      .thenComparing(CustomerInfo::id);

  // ---- the ageing ----

  /** GET /sales/reports/ageing?asOf&customerId: {@code asOf} the work date when left out. */
  public AgeingReport ageing(RequestContext rc, LocalDate asOf, Long customerId) {
    permissions.require(rc, READ);
    LocalDate day = asOf != null ? asOf : rc.workDate();
    return uowFactory.executeReadOnly(uow -> {
      long companyId = rc.companyId();
      Map<Long, List<Ageing.Open>> open = new LinkedHashMap<>();
      for (OpenAt o : loadOpenAt.execute(uow, new LoadOpenAtOperation.Input(companyId, customerId, day,
          undoneBefore(rc, day)))) {
        open.computeIfAbsent(o.customerId(), k -> new ArrayList<>()).add(new Ageing.Open(o.dueDate(), o.open()));
      }
      Map<Long, CustomerInfo> infos = customers.customers(uow, companyId, open.keySet());
      List<AgeingRow> rows = new ArrayList<>();
      Ageing.Buckets totals = Ageing.Buckets.ZERO;
      for (var e : open.entrySet()) {
        Ageing.Buckets b = Ageing.of(e.getValue(), day);
        CustomerInfo c = infos.get(e.getKey()); // a deleted customer keeps their entries; shown by id
        rows.add(new AgeingRow(e.getKey(), c == null ? null : c.customerNo(),
            c == null ? "#" + e.getKey() : c.name(), b));
        totals = totals.plus(b);
      }
      rows.sort(Comparator.comparing(AgeingRow::customerNo, Comparator.nullsLast(Comparator.naturalOrder()))
          .thenComparing(AgeingRow::customerId));
      return new AgeingReport(day, company.baseCurrency(uow, companyId).getCurrencyCode(), rows, totals);
    });
  }

  private List<OpenAt> openAt(UnitOfWork uow, RequestContext rc, long customerId, LocalDate day) {
    return loadOpenAt.execute(uow, new LoadOpenAtOperation.Input(rc.companyId(), customerId, day,
        undoneBefore(rc, day)));
  }

  /** The start of the day after {@code day} in the company's zone, UTC as unapplied_at is stored. */
  private static LocalDateTime undoneBefore(RequestContext rc, LocalDate day) {
    return LocalDateTime.ofInstant(day.plusDays(1).atStartOfDay(rc.companyZone()).toInstant(), ZoneOffset.UTC);
  }

  private Language companyLanguage(UnitOfWork uow, long companyId) {
    return findCompanyLanguage.execute(uow, companyId).flatMap(Language::fromCode).orElse(Language.DEFAULT);
  }

  // ---- printing (§29.4) ----

  /**
   * The statements to print, loaded one at a time: each in {@code asked} or
   * else its customer's language. Ids that are no live customer are left
   * out.
   */
  public List<Printable> printables(RequestContext rc, List<Long> customerIds, LocalDate from, LocalDate to,
      Language asked) {
    permissions.require(rc, READ);
    period(rc, from, to); // refused before anything is printed
    return uowFactory.executeReadOnly(uow -> {
      Language companyLanguage = companyLanguage(uow, rc.companyId());
      Map<Long, CustomerInfo> infos = customers.customers(uow, rc.companyId(), customerIds);
      List<Printable> out = new ArrayList<>();
      for (long id : customerIds) {
        CustomerInfo c = infos.get(id);
        if (c != null) {
          Language language = asked != null ? asked : Language.fromCode(c.language()).orElse(companyLanguage);
          out.add(new Printable(id, language, context -> print(rc, c, companyLanguage, from, to, context)));
        }
      }
      return out;
    });
  }

  /** One statement to print: its customer, its language, and its page, built when printed. */
  public record Printable(long customerId, Language language,
      java.util.function.Function<DocumentPrint.Context, DocumentPrint.Printed> page) {
  }

  private DocumentPrint.Printed print(RequestContext rc, CustomerInfo c, Language companyLanguage, LocalDate from,
      LocalDate to, DocumentPrint.Context context) {
    Data d = uowFactory.executeReadOnly(uow -> data(uow, rc, c, companyLanguage, from, to));
    return page(d, context);
  }

  private static final String STATEMENT = "salesCustomerStatement";

  /** The statement's page (pdf/customer-statement.html), in the context's language. */
  DocumentPrint.Printed page(Data d, DocumentPrint.Context c) {
    PdfFormats f = c.formats();
    Statement s = view(d, c.language());
    String title = c.label(STATEMENT, LabelKeys.report(STATEMENT) + ".print.title", LabelKeys.report(STATEMENT));
    String number = s.customerNo() == null ? "" : " " + s.customerNo();

    List<PdfPages.Detail> details = new ArrayList<>();
    details.add(new PdfPages.Detail(c.label("customerId", LabelKeys.report(STATEMENT) + ".param.customerId"),
        s.customerNo() == null ? s.customerName() : s.customerName() + " (" + s.customerNo() + ")"));
    details.add(new PdfPages.Detail(c.label("period", LabelKeys.report(STATEMENT) + ".print.period"),
        f.date(s.from()) + " - " + f.date(s.to())));
    details.add(new PdfPages.Detail(c.label("currency", LabelKeys.report(STATEMENT) + ".print.currency"),
        s.currency()));

    Map<String, Object> model = new HashMap<>();
    model.put("billToLabel", label(c, "billTo"));
    model.put("billTo", SalesInvoicePrintService.address(d.customer().name(), d.customer().addressLine1(),
        d.customer().addressLine2(), d.customer().city(), d.customer().provinceCode(), d.customer().postalCode(),
        d.customer().countryCode(), c.language().locale()));
    Map<String, Object> labels = new HashMap<>();
    for (String k : List.of("date", "document", "dueDate", "charge", "credit", "balance", "opening", "closing",
        "ageing", "current", "days1To30", "days31To60", "days61To90", "over90", "total", "noLines", "amountDue")) {
      labels.put(k, label(c, k));
    }
    model.put("labels", labels);
    model.put("opening", money(f, s.opening(), s.currency()));
    model.put("openingDate", f.shortDate(s.from()));
    List<Map<String, Object>> lines = new ArrayList<>();
    for (Line l : s.lines()) {
      Map<String, Object> m = new HashMap<>();
      m.put("date", f.shortDate(l.entryDate()));
      m.put("description", l.description());
      m.put("dueDate", l.dueDate() == null ? "" : f.shortDate(l.dueDate()));
      m.put("charge", l.charge() == null ? "" : number(f, l.charge(), s.currency()));
      m.put("credit", l.credit() == null ? "" : number(f, l.credit(), s.currency()));
      m.put("balance", number(f, l.balance(), s.currency()));
      lines.add(m);
    }
    model.put("lines", lines);
    model.put("closing", money(f, s.closing(), s.currency()));
    model.put("closingDate", f.shortDate(s.to()));
    Ageing.Buckets a = s.ageing();
    model.put("ageing", Map.of("current", number(f, a.current(), s.currency()),
        "days1To30", number(f, a.days1To30(), s.currency()), "days31To60", number(f, a.days31To60(), s.currency()),
        "days61To90", number(f, a.days61To90(), s.currency()), "over90", number(f, a.over90(), s.currency()),
        "total", money(f, a.total(), s.currency())));
    String body = c.pages().template("pdf/customer-statement.html").execute(model);

    CompanyHeaders.Header company = c.company();
    String printed = c.label("printed", "pdf.printed") + " " + f.timestamp(c.printedAt());
    String running = title + number;
    PdfPages.Page page = new PdfPages.Page(c.language(), title, company == null ? null : company.name(), details,
        running, company == null ? printed : company.name() + " · " + printed, false, body,
        company == null ? null : company.logo(), SalesInvoicePrintService.companyLines(company, c), null);
    return new DocumentPrint.Printed(title + number + " " + s.to(), page);
  }

  private static String label(DocumentPrint.Context c, String key) {
    return c.label(key, LabelKeys.report(STATEMENT) + ".print." + key);
  }

  private static String money(PdfFormats f, BigDecimal amount, String currency) {
    return f.money(amount, currency);
  }

  private static String number(PdfFormats f, BigDecimal amount, String currency) {
    int digits;
    try {
      digits = java.util.Currency.getInstance(currency).getDefaultFractionDigits();
    } catch (IllegalArgumentException | NullPointerException e) {
      digits = 2;
    }
    return f.number(amount, digits);
  }

  /** For tests: a statement's page built directly, as the PDF routes build it. */
  Optional<DocumentPrint.Printed> pageFor(RequestContext rc, long customerId, LocalDate from, LocalDate to,
      DocumentPrint.Context context) {
    return uowFactory.executeReadOnly(uow -> customers.customer(uow, rc.companyId(), customerId)
        .map(c -> data(uow, rc, c, companyLanguage(uow, rc.companyId()), from, to)))
        .map(d -> page(d, context));
  }
}
