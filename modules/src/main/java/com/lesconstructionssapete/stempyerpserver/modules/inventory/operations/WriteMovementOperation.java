package com.lesconstructionssapete.stempyerpserver.modules.inventory.operations;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.EntryApplication;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryApi.EntryType;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.LedgerRepository;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.ValueEntryKind;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/**
 * One costed and applied movement: its entry, its value entries (DIRECT, and
 * ADJUSTMENT when not zero), its applications to the entries still open and
 * what each has left (§30.4), and the balance it leaves, which the caller has
 * locked. Returns the entry's id.
 */
public class WriteMovementOperation implements Operation<WriteMovementOperation.Input, WriteMovementOperation.Output> {

  /**
   * @param direct     the DIRECT value entry, signed
   * @param adjustment the ADJUSTMENT value entry, signed; none when zero
   * @param open       the entries open there before it, oldest first
   * @param applied    what the movement applied to them
   */
  public record Input(long companyId, long productId, long locationId, EntryType entryType, BigDecimal quantity,
      LocalDate postingDate, String sourceType, Long sourceId, String sourceNo, Long sourceLineId,
      Long appliesToEntryId, boolean costedWhileNegative, BigDecimal direct, BigDecimal adjustment,
      List<EntryApplication.Open> open, EntryApplication.Result applied,
      long balanceId, BigDecimal onHand, BigDecimal value, BigDecimal averageCost, Instant at, long userId) {
  }

  /** @param open the entries open there after it, oldest first */
  public record Output(long entryId, List<EntryApplication.Open> open) {
  }

  private final LedgerRepository ledger;

  public WriteMovementOperation(LedgerRepository ledger) {
    this.ledger = ledger;
  }

  @Override
  public Output execute(UnitOfWork uow, Input in) {
    long entryId = ledger.insertEntry(uow, in.companyId(), in.productId(), in.locationId(), in.entryType(),
        in.quantity(), in.applied().remaining(), in.postingDate(), in.sourceType(), in.sourceId(), in.sourceNo(), in.sourceLineId(),
        in.appliesToEntryId(), in.costedWhileNegative(), in.at(), in.userId());
    ledger.insertValueEntry(uow, in.companyId(), entryId, ValueEntryKind.DIRECT, in.direct(), in.postingDate(), in.at(),
        in.userId());
    if (in.adjustment().signum() != 0) {
      ledger.insertValueEntry(uow, in.companyId(), entryId, ValueEntryKind.ADJUSTMENT, in.adjustment(), in.postingDate(),
          in.at(), in.userId());
    }
    boolean inbound = in.quantity().signum() > 0;
    for (EntryApplication.Applied a : in.applied().applied()) {
      ledger.insertApplication(uow, in.companyId(), in.productId(), in.locationId(),
          inbound ? entryId : a.entryId(), inbound ? a.entryId() : entryId, a.quantity(), in.at(), in.userId());
    }
    for (EntryApplication.Changed c : in.applied().changed()) {
      ledger.setRemaining(uow, c.entryId(), c.remaining());
    }
    List<EntryApplication.Open> after = EntryApplication.after(in.open(), in.applied(), entryId, in.postingDate());
    ledger.updateBalance(uow, in.balanceId(), in.onHand(), in.value(), in.averageCost(),
        after.stream().map(EntryApplication.Open::entryId).toList(), in.at());
    return new Output(entryId, after);
  }
}
