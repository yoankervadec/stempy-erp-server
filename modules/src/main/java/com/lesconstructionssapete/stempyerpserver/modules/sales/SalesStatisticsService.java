package com.lesconstructionssapete.stempyerpserver.modules.sales;

import java.math.BigDecimal;
import java.time.LocalDate;

import com.lesconstructionssapete.stempyerpserver.modules.company.CompanyApi;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesRepository.CustomerActivity;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesRepository.Statistics;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.LoadCustomerActivityOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.LoadSalesStatisticsOperation;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWorkFactory;
import com.lesconstructionssapete.stempyerpserver.platform.error.ValidationFailedException;
import com.lesconstructionssapete.stempyerpserver.platform.security.PermissionChecker;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;

/**
 * Sales figures in the company's base currency (docs/ARCHITECTURE.md §23.15
 * D16), from the base amounts posting writes on each document: net sales are
 * posted invoices' revenue minus posted credit notes', excluding tax, by
 * document date. Drafts don't count. A cancelled invoice (credited in full)
 * still counts, and so does its credit note: they cancel out.
 */
public class SalesStatisticsService {

  /** Reading invoices is enough: these are their own amounts, added up. */
  public static final String READ = SalesModule.INVOICE + ".read";

  /** salesStatistics: a period's figures. */
  public record PeriodStatistics(LocalDate from, LocalDate to, String currency, BigDecimal netSales, long invoices,
      long creditNotes) {
  }

  /**
   * salesCustomerStatistics: one customer's. {@code year} is the calendar
   * year of the company's today; {@code lastInvoiceDate} null when none.
   */
  public record CustomerStatistics(long customerId, int year, String currency, BigDecimal salesThisYear,
      BigDecimal salesLastYear, long postedInvoices, long openDrafts, LocalDate lastInvoiceDate) {
  }

  private final UnitOfWorkFactory uowFactory;
  private final PermissionChecker permissions;
  private final CompanyApi company;
  private final LoadSalesStatisticsOperation loadStatistics;
  private final LoadCustomerActivityOperation loadActivity;

  public SalesStatisticsService(UnitOfWorkFactory uowFactory, PermissionChecker permissions, CompanyApi company,
      LoadSalesStatisticsOperation loadStatistics, LoadCustomerActivityOperation loadActivity) {
    this.uowFactory = uowFactory;
    this.permissions = permissions;
    this.company = company;
    this.loadStatistics = loadStatistics;
    this.loadActivity = loadActivity;
  }

  public PeriodStatistics period(RequestContext rc, LocalDate from, LocalDate to) {
    permissions.require(rc, READ);
    if (to.isBefore(from)) {
      throw ValidationFailedException.field("to", "BEFORE_FROM", "must be on or after from");
    }
    long companyId = rc.companyId();
    return uowFactory.executeReadOnly(uow -> {
      Statistics s = loadStatistics.execute(uow, new LoadSalesStatisticsOperation.Input(companyId, null, from, to));
      return new PeriodStatistics(from, to, company.baseCurrency(uow, companyId).getCurrencyCode(), s.netSales(),
          s.invoices(), s.creditNotes());
    });
  }

  public CustomerStatistics customer(RequestContext rc, long customerId) {
    permissions.require(rc, READ);
    long companyId = rc.companyId();
    int year = rc.today().getYear();
    return uowFactory.executeReadOnly(uow -> {
      Statistics thisYear = loadStatistics.execute(uow, new LoadSalesStatisticsOperation.Input(companyId,
          customerId, LocalDate.of(year, 1, 1), LocalDate.of(year, 12, 31)));
      Statistics lastYear = loadStatistics.execute(uow, new LoadSalesStatisticsOperation.Input(companyId,
          customerId, LocalDate.of(year - 1, 1, 1), LocalDate.of(year - 1, 12, 31)));
      CustomerActivity activity = loadActivity.execute(uow,
          new LoadCustomerActivityOperation.Input(companyId, customerId));
      return new CustomerStatistics(customerId, year, company.baseCurrency(uow, companyId).getCurrencyCode(),
          thisYear.netSales(), lastYear.netSales(), activity.postedInvoices(), activity.drafts(),
          activity.lastInvoiceDate());
    });
  }
}
