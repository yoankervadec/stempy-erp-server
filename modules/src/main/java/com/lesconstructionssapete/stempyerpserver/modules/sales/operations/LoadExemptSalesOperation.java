package com.lesconstructionssapete.stempyerpserver.modules.sales.operations;

import java.time.LocalDate;
import java.util.List;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesRepository;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesRepository.ExemptSale;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** The posted documents with a tax exemption over a period, by date (§19.7); of one type when given. */
public class LoadExemptSalesOperation implements Operation<LoadExemptSalesOperation.Input, List<ExemptSale>> {

  /** @param code null: every type */
  public record Input(long companyId, LocalDate from, LocalDate to, String code) {
  }

  private final SalesRepository sales;

  public LoadExemptSalesOperation(SalesRepository sales) {
    this.sales = sales;
  }

  @Override
  public List<ExemptSale> execute(UnitOfWork uow, Input in) {
    return sales.exemptSales(uow, in.companyId(), in.from(), in.to(), in.code());
  }
}
