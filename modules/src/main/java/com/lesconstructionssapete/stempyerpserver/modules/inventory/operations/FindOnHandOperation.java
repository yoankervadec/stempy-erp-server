package com.lesconstructionssapete.stempyerpserver.modules.inventory.operations;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.List;
import java.util.Map;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.LedgerRepository;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** What is on hand, by [product id, location id], read without locks; absent: none ever. */
public class FindOnHandOperation implements Operation<FindOnHandOperation.Input, Map<List<Long>, BigDecimal>> {

  public record Input(long companyId, Collection<Long> productIds, Collection<Long> locationIds) {
  }

  private final LedgerRepository ledger;

  public FindOnHandOperation(LedgerRepository ledger) {
    this.ledger = ledger;
  }

  @Override
  public Map<List<Long>, BigDecimal> execute(UnitOfWork uow, Input in) {
    return ledger.onHand(uow, in.companyId(), in.productIds(), in.locationIds());
  }
}
