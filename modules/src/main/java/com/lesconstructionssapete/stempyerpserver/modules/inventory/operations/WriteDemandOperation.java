package com.lesconstructionssapete.stempyerpserver.modules.inventory.operations;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.ReservationRepository;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/**
 * A document's demand as it is now (§30.5): its lines inserted, changed or
 * deleted. Reservations are the allocation job's: a line deleted or wanting
 * less keeps what it holds until the job's next run.
 */
public class WriteDemandOperation implements Operation<WriteDemandOperation.Input, Void> {

  /**
   * @param id      the line's row; null: a new line
   * @param pending the job is to decide for it again (new, or what it wants changed)
   */
  public record Line(Long id, long lineId, long productId, long locationId, BigDecimal quantity, boolean pending) {
  }

  public record Input(long companyId, String demandType, long demandId, String demandNo, Instant orderedAt,
      List<Line> lines, List<Long> deleted, Instant now, long userId) {
  }

  private final ReservationRepository reservations;

  public WriteDemandOperation(ReservationRepository reservations) {
    this.reservations = reservations;
  }

  @Override
  public Void execute(UnitOfWork uow, Input in) {
    in.deleted().forEach(id -> reservations.deleteDemand(uow, id));
    for (Line l : in.lines()) {
      // a row known only from committed data may be one this transaction deleted: then it is a new line
      boolean updated = l.id() != null && reservations.updateDemand(uow, l.id(), in.demandNo(), l.productId(),
          l.locationId(), l.quantity(), in.orderedAt(), l.pending(), in.now(), in.userId());
      if (!updated) {
        reservations.insertDemand(uow, in.companyId(), in.demandType(), in.demandId(), in.demandNo(), l.lineId(),
            l.productId(), l.locationId(), l.quantity(), in.orderedAt(), in.now(), in.userId());
      }
    }
    return null;
  }
}
