package com.lesconstructionssapete.stempyerpserver.modules.pos.operations;

import java.util.Map;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosCheckoutRepository;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosCheckoutRepository.SessionSales;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosCheckoutRepository.TenderTaking;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** What a drawer session's completed carts took: the totals, and per tender type what was handed over. */
public class LoadSessionSalesOperation implements Operation<LoadSessionSalesOperation.Input,
    LoadSessionSalesOperation.Output> {

  public record Input(long companyId, long sessionId) {
  }

  /** @param byTender tender type id -> what was handed over in it (cash before change) */
  public record Output(SessionSales sales, Map<Long, TenderTaking> byTender) {
  }

  private final PosCheckoutRepository checkout;

  public LoadSessionSalesOperation(PosCheckoutRepository checkout) {
    this.checkout = checkout;
  }

  @Override
  public Output execute(UnitOfWork uow, Input in) {
    return new Output(checkout.sessionSales(uow, in.companyId(), in.sessionId()),
        checkout.sessionTenders(uow, in.companyId(), in.sessionId()));
  }
}
