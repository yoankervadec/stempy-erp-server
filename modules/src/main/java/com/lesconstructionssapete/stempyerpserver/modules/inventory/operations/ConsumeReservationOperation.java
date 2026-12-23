package com.lesconstructionssapete.stempyerpserver.modules.inventory.operations;

import java.math.BigDecimal;
import java.time.Instant;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.Allocation.Key;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.ReservationRepository;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/**
 * A posting took stock out for a reserved line (§30.5): the line's
 * reservation of stock on hand at the location gives up as much, at most
 * what it holds. The caller holds the balance's lock and moves its reserved
 * by what this returns.
 */
public class ConsumeReservationOperation implements Operation<ConsumeReservationOperation.Input, BigDecimal> {

  /** @param quantity what the posting took out, above zero */
  public record Input(long companyId, Key line, long locationId, BigDecimal quantity, Instant now, long userId) {
  }

  private final ReservationRepository reservations;

  public ConsumeReservationOperation(ReservationRepository reservations) {
    this.reservations = reservations;
  }

  @Override
  public BigDecimal execute(UnitOfWork uow, Input in) {
    return reservations.lockOnHandReservation(uow, in.companyId(), in.line(), in.locationId()).map(r -> {
      BigDecimal take = in.quantity().min(r.quantity());
      reservations.setReservation(uow, r.id(), r.quantity().subtract(take), in.now(), in.userId());
      return take;
    }).orElse(BigDecimal.ZERO);
  }
}
