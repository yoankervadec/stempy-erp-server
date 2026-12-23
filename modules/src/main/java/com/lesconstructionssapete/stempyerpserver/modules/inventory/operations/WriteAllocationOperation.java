package com.lesconstructionssapete.stempyerpserver.modules.inventory.operations;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.Allocation.Key;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.DemandStatus;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.LedgerRepository;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.ReservationRepository;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.ReservationRepository.ReservationRow;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/**
 * One run of the allocation job at a (product, location), written (§30.5):
 * the reservations of stock on hand there as decided, the lines' statuses,
 * and the balance's reserved, their sum. The caller holds the balance's lock.
 */
public class WriteAllocationOperation implements Operation<WriteAllocationOperation.Input, Void> {

  /**
   * @param current  the reservations there, as loaded
   * @param held     what each line holds now
   * @param statuses the lines decided, by demand row id
   */
  public record Input(long companyId, long productId, long locationId, long balanceId, List<ReservationRow> current,
      Map<Key, BigDecimal> held, Map<Long, DemandStatus> statuses, Instant now, long userId) {
  }

  private final LedgerRepository ledger;
  private final ReservationRepository reservations;

  public WriteAllocationOperation(LedgerRepository ledger, ReservationRepository reservations) {
    this.ledger = ledger;
    this.reservations = reservations;
  }

  @Override
  public Void execute(UnitOfWork uow, Input in) {
    BigDecimal total = BigDecimal.ZERO;
    for (Map.Entry<Key, BigDecimal> e : in.held().entrySet()) {
      ReservationRow row = in.current().stream().filter(r -> r.key().equals(e.getKey())).findFirst().orElse(null);
      BigDecimal q = e.getValue();
      if (row == null) {
        if (q.signum() > 0) {
          reservations.insertOnHandReservation(uow, in.companyId(), e.getKey(), in.productId(), in.locationId(), q,
              in.now(), in.userId());
        }
      } else if (row.quantity().compareTo(q) != 0) {
        reservations.setReservation(uow, row.id(), q, in.now(), in.userId());
      }
      total = total.add(q);
    }
    in.statuses().forEach((id, status) -> reservations.setDemandStatus(uow, id, status, in.now()));
    ledger.setReserved(uow, in.balanceId(), total, in.now());
    return null;
  }
}
