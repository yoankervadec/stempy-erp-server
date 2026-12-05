package com.lesconstructionssapete.stempyerpserver.modules.sales.operations;

import java.time.LocalDate;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesRepository;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesRepository.Statistics;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** Net sales and document counts over a period, in the base currency; one customer's when given (§23.15 D16). */
public class LoadSalesStatisticsOperation implements Operation<LoadSalesStatisticsOperation.Input, Statistics> {

  /** @param customerId null: every customer */
  public record Input(long companyId, Long customerId, LocalDate from, LocalDate to) {
  }

  private final SalesRepository sales;

  public LoadSalesStatisticsOperation(SalesRepository sales) {
    this.sales = sales;
  }

  @Override
  public Statistics execute(UnitOfWork uow, Input in) {
    return sales.statistics(uow, in.companyId(), in.customerId(), in.from(), in.to());
  }
}
