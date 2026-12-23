package com.lesconstructionssapete.stempyerpserver.modules.inventory.operations;

import java.util.List;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.ReservationRepository;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.ReservationRepository.DemandRow;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** A document's demand rows, read without locks (§30.5). */
public class FindDemandOperation implements Operation<FindDemandOperation.Input, List<DemandRow>> {

  public record Input(long companyId, String demandType, long demandId) {
  }

  private final ReservationRepository reservations;

  public FindDemandOperation(ReservationRepository reservations) {
    this.reservations = reservations;
  }

  @Override
  public List<DemandRow> execute(UnitOfWork uow, Input in) {
    return reservations.demandRows(uow, in.companyId(), in.demandType(), in.demandId());
  }
}
