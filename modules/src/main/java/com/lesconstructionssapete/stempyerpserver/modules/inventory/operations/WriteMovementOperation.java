package com.lesconstructionssapete.stempyerpserver.modules.inventory.operations;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryApi.EntryType;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.LedgerRepository;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.ValueEntryKind;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/**
 * One costed movement: its entry, its value entries (DIRECT, and ADJUSTMENT
 * when not zero) and the balance it leaves, which the caller has locked.
 * Returns the entry's id.
 */
public class WriteMovementOperation implements Operation<WriteMovementOperation.Input, Long> {

  /**
   * @param direct     the DIRECT value entry, signed
   * @param adjustment the ADJUSTMENT value entry, signed; none when zero
   */
  public record Input(long companyId, long productId, long locationId, EntryType entryType, BigDecimal quantity,
      LocalDate postingDate, String sourceType, Long sourceId, String sourceNo, Long sourceLineId,
      Long appliesToEntryId, boolean costedWhileNegative, BigDecimal direct, BigDecimal adjustment,
      long balanceId, BigDecimal onHand, BigDecimal value, BigDecimal averageCost, Instant at, long userId) {
  }

  private final LedgerRepository ledger;

  public WriteMovementOperation(LedgerRepository ledger) {
    this.ledger = ledger;
  }

  @Override
  public Long execute(UnitOfWork uow, Input in) {
    long entryId = ledger.insertEntry(uow, in.companyId(), in.productId(), in.locationId(), in.entryType(),
        in.quantity(), in.postingDate(), in.sourceType(), in.sourceId(), in.sourceNo(), in.sourceLineId(),
        in.appliesToEntryId(), in.costedWhileNegative(), in.at(), in.userId());
    ledger.insertValueEntry(uow, in.companyId(), entryId, ValueEntryKind.DIRECT, in.direct(), in.postingDate(), in.at(),
        in.userId());
    if (in.adjustment().signum() != 0) {
      ledger.insertValueEntry(uow, in.companyId(), entryId, ValueEntryKind.ADJUSTMENT, in.adjustment(), in.postingDate(),
          in.at(), in.userId());
    }
    ledger.updateBalance(uow, in.balanceId(), in.onHand(), in.value(), in.averageCost(), in.at());
    return entryId;
  }
}
