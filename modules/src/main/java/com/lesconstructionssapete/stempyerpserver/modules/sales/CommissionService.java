package com.lesconstructionssapete.stempyerpserver.modules.sales;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Currency;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import com.fasterxml.jackson.databind.JsonNode;
import com.lesconstructionssapete.stempyerpserver.modules.company.CompanyApi;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemsApi;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemsApi.ProductInfo;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesRepository.PostingInvoice;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesRepository.PostingLine;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesStaffRepository.EntryRow;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesStaffRepository.LineCommission;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesStaffRepository.PlanRates;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesStaffRepository.PostedByStaff;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesStaffRepository.StaffRow;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesStaffRepository.StaffTotals;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.LoadCommissionReportOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.LoadInvoiceForPostingOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.LoadLineCommissionsOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.ReassignSalesStaffOperation;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWorkFactory;
import com.lesconstructionssapete.stempyerpserver.platform.error.ConflictException;
import com.lesconstructionssapete.stempyerpserver.platform.error.ResourceNotFoundException;
import com.lesconstructionssapete.stempyerpserver.platform.error.ValidationFailedException;
import com.lesconstructionssapete.stempyerpserver.platform.security.PermissionChecker;
import com.lesconstructionssapete.stempyerpserver.platform.security.UserDirectory;
import com.lesconstructionssapete.stempyerpserver.platform.security.UserDirectory.UserSummary;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;
import com.lesconstructionssapete.stempyerpserver.platform.write.EntityChanged.FieldChange;
import com.lesconstructionssapete.stempyerpserver.shared.Money;

/**
 * Commissions after posting (docs/ARCHITECTURE.md §33.11): moving a posted
 * invoice's lines to another sales staff member, and the reports.
 *
 * <p>
 * A reassignment never touches the invoice's amounts. For each line it moves,
 * what the line earned the others (net of earlier moves) is reversed, and the
 * new member earns the same basis at their plan's rate today; a line that
 * earned nothing yet (posted before commissions existed) earns from its
 * amount at the invoice's rate. Audited on the invoice.
 */
public class CommissionService {

  public static final String READ = "sales.commission.read";
  public static final String REASSIGN = "sales.salesStaff.reassign";

  /** One row of salesCommissions. */
  public record CommissionRow(long salesStaffId, String code, String name, BigDecimal netSales,
      BigDecimal commission) {
  }

  public record Totals(BigDecimal netSales, BigDecimal commission) {
  }

  /** salesCommissions: each sales staff member's period. */
  public record CommissionReport(LocalDate from, LocalDate to, String currency, List<CommissionRow> rows,
      Totals totals) {
  }

  /** One row of salesByStaff: the user who posted the documents. */
  public record SalesByStaffRow(long staffId, String userNo, String name, long invoices, long creditNotes,
      BigDecimal netSales) {
  }

  /** salesByStaff: who made the period's sales. */
  public record StaffReport(LocalDate from, LocalDate to, String currency, List<SalesByStaffRow> rows, Totals totals) {
  }

  private final UnitOfWorkFactory uowFactory;
  private final PermissionChecker permissions;
  private final ItemsApi items;
  private final CompanyApi company;
  private final UserDirectory users;
  private final Clock clock;
  private final CommissionPostingService recorder;
  private final LoadInvoiceForPostingOperation loadInvoice;
  private final LoadLineCommissionsOperation loadLineCommissions;
  private final ReassignSalesStaffOperation reassign;
  private final LoadCommissionReportOperation loadReport;

  public CommissionService(UnitOfWorkFactory uowFactory, PermissionChecker permissions, ItemsApi items,
      CompanyApi company, UserDirectory users, Clock clock, CommissionPostingService recorder,
      LoadInvoiceForPostingOperation loadInvoice, LoadLineCommissionsOperation loadLineCommissions,
      ReassignSalesStaffOperation reassign, LoadCommissionReportOperation loadReport) {
    this.uowFactory = uowFactory;
    this.permissions = permissions;
    this.items = items;
    this.company = company;
    this.users = users;
    this.clock = clock;
    this.recorder = recorder;
    this.loadInvoice = loadInvoice;
    this.loadLineCommissions = loadLineCommissions;
    this.reassign = reassign;
    this.loadReport = loadReport;
  }

  // ---- reassignment ----

  /**
   * Moves a posted invoice's lines to {@code salesStaffId}: the one numbered
   * {@code lineNo}, or every line and the header when null. The body is
   * {@code {"salesStaffId": id, "lineNo": n, "version": v}}; lineNo and
   * version may be left out, version being the one the caller last read
   * (left out: as it stands).
   */
  public void reassign(RequestContext rc, long invoiceId, JsonNode body) {
    permissions.require(rc, REASSIGN); // before the body is read (docs/ARCHITECTURE.md §16.4)
    long salesStaffId = required(body, "salesStaffId");
    Long lineNo = optional(body, "lineNo");
    Long expectedVersion = optional(body, "version");
    uowFactory.execute(uow -> {
      reassign(uow, rc, invoiceId, salesStaffId, lineNo, expectedVersion);
      return null;
    });
  }

  private static long required(JsonNode body, String field) {
    Long value = optional(body, field);
    if (value == null) {
      throw ValidationFailedException.field(field, "REQUIRED", "is required");
    }
    return value;
  }

  private static Long optional(JsonNode body, String field) {
    JsonNode node = body == null ? null : body.get(field);
    if (node == null || node.isNull()) {
      return null;
    }
    if (!node.isIntegralNumber() || !node.canConvertToLong()) {
      throw ValidationFailedException.field(field, "INVALID_VALUE", "must be an integer");
    }
    return node.asLong();
  }

  private void reassign(UnitOfWork uow, RequestContext rc, long invoiceId, long salesStaffId, Long lineNo,
      Long expectedVersion) {
    long companyId = rc.companyId();
    var loaded = loadInvoice.execute(uow, new LoadInvoiceForPostingOperation.Input(companyId, invoiceId))
        .orElseThrow(() -> new ResourceNotFoundException("NOT_FOUND", "salesInvoice not found"));
    PostingInvoice invoice = loaded.invoice();
    if (invoice.status() == InvoiceStatus.DRAFT) {
      throw new ConflictException("NOT_POSTED", "A draft's sales staff are changed by editing it");
    }
    if (expectedVersion != null && expectedVersion != invoice.version()) {
      throw new ConflictException("VERSION_CONFLICT", "salesInvoice was changed by someone else; reload and retry");
    }
    StaffRow target = staff(uow, companyId, salesStaffId);
    List<PostingLine> lines = lineNo == null ? loaded.lines()
        : List.of(loaded.lines().stream().filter(l -> l.lineNo() == lineNo).findFirst()
            .orElseThrow(() -> ValidationFailedException.field("lineNo", "UNKNOWN_LINE", "the invoice has no line "
                + lineNo)));

    Map<Long, List<LineCommission>> earned = new LinkedHashMap<>();
    loadLineCommissions.execute(uow, invoiceId).forEach(c -> earned.computeIfAbsent(c.lineId(),
        k -> new ArrayList<>()).add(c));
    Set<Long> productIds = new LinkedHashSet<>();
    lines.stream().map(PostingLine::productId).filter(Objects::nonNull).forEach(productIds::add);
    Map<Long, ProductInfo> products = productIds.isEmpty() ? Map.of() : items.products(uow, companyId, productIds);
    Map<Long, PlanRates> plans = recorder.plans(uow, companyId, List.of(target));
    Currency base = company.baseCurrency(uow, companyId);
    boolean creditNote = invoice.kind() == InvoiceKind.CREDIT_NOTE;

    List<EntryRow> entries = new ArrayList<>();
    List<Long> moved = new ArrayList<>();
    Map<String, FieldChange> changes = new LinkedHashMap<>();
    for (PostingLine line : lines) {
      Long from = line.salesStaffId();
      List<LineCommission> others = earned.getOrDefault(line.id(), List.of()).stream()
          .filter(c -> c.salesStaffId() != salesStaffId).toList();
      boolean earnedBefore = earned.containsKey(line.id());
      if (salesStaffId == (from == null ? -1 : from) && others.isEmpty()) {
        continue; // already theirs
      }
      Money basis = null;
      for (LineCommission c : others) {
        entries.add(new EntryRow(companyId, c.salesStaffId(), invoiceId, line.id(), invoice.invoiceDate(),
            CommissionEntryKind.REASSIGNMENT, null, c.basisAmount().negate(), rate(c),
            c.commissionAmount().negate()));
        Money b = Money.of(c.basisAmount(), base);
        basis = basis == null ? b : basis.plus(b);
      }
      if (!earnedBefore) {
        basis = Commissions.basis(line.lineAmount(), invoice.exchangeRate(), base, creditNote);
      }
      if (basis != null) {
        entries.add(CommissionPostingService.entry(companyId, invoiceId, line.id(), invoice.invoiceDate(),
            CommissionEntryKind.REASSIGNMENT, target, plans,
            line.productId() == null ? null : products.get(line.productId()),
            line.productId(), basis));
      }
      moved.add(line.id());
      changes.put(SalesInvoice.LINES_REL.name() + "[" + (line.lineNo() - 1) + "]."
          + SalesInvoiceLine.SALES_STAFF_ID.name(), new FieldChange(from, salesStaffId));
    }
    boolean header = lineNo == null;
    if (header && !Long.valueOf(salesStaffId).equals(invoice.salesStaffId())) {
      changes.put(SalesInvoice.SALES_STAFF_ID.name(), new FieldChange(invoice.salesStaffId(), salesStaffId));
    }
    if (changes.isEmpty()) {
      return; // nothing moves
    }
    reassign.execute(uow, new ReassignSalesStaffOperation.Input(companyId, invoiceId, salesStaffId, moved, header,
        entries, changes, clock.instant(), rc.userId(), rc.requestId()));
  }

  /** The member a reassignment goes to: live (INVALID_REFERENCE) and enabled (SALES_STAFF_DISABLED). */
  private StaffRow staff(UnitOfWork uow, long companyId, long id) {
    StaffRow s = recorder.staff(uow, companyId, Set.of(id)).get(id);
    if (s == null) {
      throw ValidationFailedException.field("salesStaffId", "INVALID_REFERENCE", "does not exist");
    }
    if (!s.enabled()) {
      throw ValidationFailedException.field("salesStaffId", "SALES_STAFF_DISABLED", "sales staff " + s.code()
          + " is disabled");
    }
    return s;
  }

  /** The rate a net amount was earned at, to 4 decimals (0 on a basis of 0). */
  private static BigDecimal rate(LineCommission c) {
    return c.basisAmount().signum() == 0 ? BigDecimal.ZERO.setScale(4)
        : c.commissionAmount().multiply(BigDecimal.valueOf(100)).divide(c.basisAmount(), 4, RoundingMode.HALF_UP);
  }

  // ---- reports ----

  public CommissionReport commissions(RequestContext rc, LocalDate from, LocalDate to, Long salesStaffId) {
    permissions.require(rc, READ);
    checkPeriod(from, to);
    long companyId = rc.companyId();
    return uowFactory.executeReadOnly(uow -> {
      List<CommissionRow> rows = new ArrayList<>();
      BigDecimal sales = BigDecimal.ZERO;
      BigDecimal commission = BigDecimal.ZERO;
      for (StaffTotals t : loadReport.execute(uow, LoadCommissionReportOperation.Input.commissions(companyId,
          salesStaffId, from, to)).commissions()) {
        rows.add(new CommissionRow(t.salesStaffId(), t.code(), t.name(), t.netSales(), t.commission()));
        sales = sales.add(t.netSales());
        commission = commission.add(t.commission());
      }
      return new CommissionReport(from, to, company.baseCurrency(uow, companyId).getCurrencyCode(), rows,
          new Totals(sales, commission));
    });
  }

  public StaffReport salesByStaff(RequestContext rc, LocalDate from, LocalDate to) {
    permissions.require(rc, SalesStatisticsService.READ);
    checkPeriod(from, to);
    long companyId = rc.companyId();
    return uowFactory.executeReadOnly(uow -> {
      List<PostedByStaff> posted = loadReport.execute(uow, LoadCommissionReportOperation.Input.byStaff(companyId,
          from, to)).byStaff();
      Map<Long, UserSummary> names = posted.isEmpty() ? Map.of()
          : users.find(uow, posted.stream().map(PostedByStaff::staffId).toList());
      List<SalesByStaffRow> rows = new ArrayList<>();
      BigDecimal sales = BigDecimal.ZERO;
      for (PostedByStaff p : posted) {
        UserSummary u = names.get(p.staffId());
        rows.add(new SalesByStaffRow(p.staffId(), u == null ? null : u.userNo(), u == null ? null : u.name(), p.invoices(),
            p.creditNotes(), p.netSales()));
        sales = sales.add(p.netSales());
      }
      return new StaffReport(from, to, company.baseCurrency(uow, companyId).getCurrencyCode(), rows,
          new Totals(sales, null));
    });
  }

  private static void checkPeriod(LocalDate from, LocalDate to) {
    if (to.isBefore(from)) {
      throw ValidationFailedException.field("to", "BEFORE_FROM", "must be on or after from");
    }
  }
}
