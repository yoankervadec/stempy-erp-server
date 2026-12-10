package com.lesconstructionssapete.stempyerpserver.modules.inventory.operations;

import java.time.Instant;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.LedgerRepository;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.LedgerRepository.BalanceRow;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/**
 * The balance of a product at a location, created if missing and locked
 * until the transaction ends. The caller locks in (product, location) order.
 */
public class LockBalanceOperation implements Operation<LockBalanceOperation.Input, BalanceRow> {

  /** @param userId the balance's creator if it is missing: who posts */
  public record Input(long companyId, long productId, long locationId, long userId, Instant now) {
  }

  private final LedgerRepository ledger;

  public LockBalanceOperation(LedgerRepository ledger) {
    this.ledger = ledger;
  }

  @Override
  public BalanceRow execute(UnitOfWork uow, Input in) {
    return ledger.lockBalance(uow, in.companyId(), in.productId(), in.locationId(), in.userId(), in.now());
  }
}
