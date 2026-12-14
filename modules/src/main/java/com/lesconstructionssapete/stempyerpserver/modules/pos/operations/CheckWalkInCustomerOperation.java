package com.lesconstructionssapete.stempyerpserver.modules.pos.operations;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosSetupRepository;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** Whether a live store's walk-in customer is this one (CustomersApi usage check). */
public class CheckWalkInCustomerOperation implements Operation<CheckWalkInCustomerOperation.Input, Boolean> {

  public record Input(long companyId, long customerId) {
  }

  private final PosSetupRepository setup;

  public CheckWalkInCustomerOperation(PosSetupRepository setup) {
    this.setup = setup;
  }

  @Override
  public Boolean execute(UnitOfWork uow, Input input) {
    return setup.isWalkInCustomer(uow, input.companyId(), input.customerId());
  }
}
