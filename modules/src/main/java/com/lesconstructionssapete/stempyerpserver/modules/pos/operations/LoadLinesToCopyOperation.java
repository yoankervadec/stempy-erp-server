package com.lesconstructionssapete.stempyerpserver.modules.pos.operations;

import java.util.Collection;
import java.util.Map;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosCustomerOrderRepository;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosCustomerOrderRepository.LineToCopy;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** Customer order lines as a change cart copies them to replace them (§33.15 step 9f2), by id. */
public class LoadLinesToCopyOperation implements Operation<LoadLinesToCopyOperation.Input, Map<Long, LineToCopy>> {

  public record Input(long companyId, Collection<Long> lineIds) {
  }

  private final PosCustomerOrderRepository orders;

  public LoadLinesToCopyOperation(PosCustomerOrderRepository orders) {
    this.orders = orders;
  }

  @Override
  public Map<Long, LineToCopy> execute(UnitOfWork uow, Input in) {
    return orders.linesToCopy(uow, in.companyId(), in.lineIds());
  }
}
