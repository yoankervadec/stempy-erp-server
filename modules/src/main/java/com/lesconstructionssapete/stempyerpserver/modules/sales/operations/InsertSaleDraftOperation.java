package com.lesconstructionssapete.stempyerpserver.modules.sales.operations;

import java.util.List;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.InvoiceKind;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesRepository;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesRepository.SaleDraft;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesRepository.SaleDraftLine;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/**
 * Writes the draft of a sale posted in the same transaction (SalesApi.postSale,
 * docs/ARCHITECTURE.md §28.12); returns its id. Not audited: posting moves it
 * at once and audits POSTED.
 */
public class InsertSaleDraftOperation implements Operation<InsertSaleDraftOperation.Input, Long> {

  public record Input(InvoiceKind kind, SaleDraft draft, List<SaleDraftLine> lines) {
  }

  private final SalesRepository sales;

  public InsertSaleDraftOperation(SalesRepository sales) {
    this.sales = sales;
  }

  @Override
  public Long execute(UnitOfWork uow, Input in) {
    return sales.insertSaleDraft(uow, in.kind(), in.draft(), in.lines());
  }
}
