package com.lesconstructionssapete.stempyerpserver.modules.sales;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import com.lesconstructionssapete.stempyerpserver.modules.company.CompanyApi;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesRepository.ExemptSale;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.LoadExemptSalesOperation;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWorkFactory;
import com.lesconstructionssapete.stempyerpserver.platform.error.ValidationFailedException;
import com.lesconstructionssapete.stempyerpserver.platform.security.PermissionChecker;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;

/**
 * The exempt sales report (docs/ARCHITECTURE.md §19.7): every posted invoice
 * and credit note with a tax exemption over a period, with its certificate's
 * number and holder, its amount before tax in the base currency (credit
 * notes below zero), what a tax audit asks to see. Reading invoices is
 * enough, as for the sales statistics.
 */
public class TaxExemptionReportService {

  public static final String READ = SalesModule.INVOICE + ".read";

  /** salesTaxExemptions. */
  public record Report(LocalDate from, LocalDate to, String currency, List<ExemptSale> rows, Totals totals) {
  }

  public record Totals(BigDecimal baseSubtotal) {
  }

  private final UnitOfWorkFactory uowFactory;
  private final PermissionChecker permissions;
  private final CompanyApi company;
  private final LoadExemptSalesOperation loadExemptSales;

  public TaxExemptionReportService(UnitOfWorkFactory uowFactory, PermissionChecker permissions, CompanyApi company,
      LoadExemptSalesOperation loadExemptSales) {
    this.uowFactory = uowFactory;
    this.permissions = permissions;
    this.company = company;
    this.loadExemptSales = loadExemptSales;
  }

  /** 422 BEFORE_FROM when {@code to} is before {@code from}; {@code code} null: every type. */
  public Report report(RequestContext rc, LocalDate from, LocalDate to, String code) {
    permissions.require(rc, READ);
    if (to.isBefore(from)) {
      throw ValidationFailedException.field("to", "BEFORE_FROM", "must be on or after from");
    }
    long companyId = rc.companyId();
    return uowFactory.executeReadOnly(uow -> {
      List<ExemptSale> rows = loadExemptSales.execute(uow, new LoadExemptSalesOperation.Input(companyId, from, to,
          code == null || code.isBlank() ? null : code));
      BigDecimal total = rows.stream().map(ExemptSale::baseSubtotal).reduce(BigDecimal.ZERO, BigDecimal::add);
      return new Report(from, to, company.baseCurrency(uow, companyId).getCurrencyCode(), rows, new Totals(total));
    });
  }
}
