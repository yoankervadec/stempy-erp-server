package com.lesconstructionssapete.stempyerpserver.modules.pos.operations;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosCartRepository;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/**
 * A cart's payment lines numbered after its products, once a save changed how
 * many those are (docs/ARCHITECTURE.md §33.4). The caller holds the cart's
 * lock.
 */
public class NumberPaymentLinesOperation implements Operation<NumberPaymentLinesOperation.Input, Void> {

  public record Input(long companyId, long transactionId) {
  }

  private final PosCartRepository carts;

  public NumberPaymentLinesOperation(PosCartRepository carts) {
    this.carts = carts;
  }

  @Override
  public Void execute(UnitOfWork uow, Input in) {
    carts.numberPayments(uow, in.companyId(), in.transactionId());
    return null;
  }
}
