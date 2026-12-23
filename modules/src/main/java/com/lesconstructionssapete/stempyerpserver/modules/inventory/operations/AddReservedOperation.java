package com.lesconstructionssapete.stempyerpserver.modules.inventory.operations;

import java.math.BigDecimal;
import java.time.Instant;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.LedgerRepository;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** Moves a locked balance's reserved by {@code delta} (§30.5). */
public class AddReservedOperation implements Operation<AddReservedOperation.Input, Void> {

  public record Input(long balanceId, BigDecimal delta, Instant now) {
  }

  private final LedgerRepository ledger;

  public AddReservedOperation(LedgerRepository ledger) {
    this.ledger = ledger;
  }

  @Override
  public Void execute(UnitOfWork uow, Input in) {
    ledger.addReserved(uow, in.balanceId(), in.delta(), in.now());
    return null;
  }
}
