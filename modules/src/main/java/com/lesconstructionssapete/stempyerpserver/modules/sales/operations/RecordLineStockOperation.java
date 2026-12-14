package com.lesconstructionssapete.stempyerpserver.modules.sales.operations;

import java.math.BigDecimal;
import java.util.Map;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesRepository;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** What posting moved for each line (§30.8): its stock entry and cost in the base currency. Returns nothing. */
public class RecordLineStockOperation implements Operation<Map<Long, RecordLineStockOperation.LineStock>, Void> {

  /** @param cost what the goods cost, positive, in the base currency */
  public record LineStock(long entryId, BigDecimal cost) {
  }

  private final SalesRepository sales;

  public RecordLineStockOperation(SalesRepository sales) {
    this.sales = sales;
  }

  @Override
  public Void execute(UnitOfWork uow, Map<Long, LineStock> byLine) {
    byLine.forEach((lineId, s) -> sales.recordLineStock(uow, lineId, s.entryId(), s.cost()));
    return null;
  }
}
