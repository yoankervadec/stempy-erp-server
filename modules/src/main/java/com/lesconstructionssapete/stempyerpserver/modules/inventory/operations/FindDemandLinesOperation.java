package com.lesconstructionssapete.stempyerpserver.modules.inventory.operations;

import java.util.List;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.ReservationRepository;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.ReservationRepository.LineRow;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** What each line of a document wants and holds, read without locks (§30.5). */
public class FindDemandLinesOperation implements Operation<FindDemandLinesOperation.Input, List<LineRow>> {

  public record Input(long companyId, String demandType, long demandId) {
  }

  private final ReservationRepository reservations;

  public FindDemandLinesOperation(ReservationRepository reservations) {
    this.reservations = reservations;
  }

  @Override
  public List<LineRow> execute(UnitOfWork uow, Input in) {
    return reservations.lines(uow, in.companyId(), in.demandType(), in.demandId());
  }
}
