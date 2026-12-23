package com.lesconstructionssapete.stempyerpserver.modules.inventory.operations;

import java.util.List;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.ReservationRepository;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.ReservationRepository.StockKey;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** Every (product, location) with a demand line or a reservation, in any company, read without locks. */
public class FindStockKeysOperation implements Operation<Void, List<StockKey>> {

  private final ReservationRepository reservations;

  public FindStockKeysOperation(ReservationRepository reservations) {
    this.reservations = reservations;
  }

  @Override
  public List<StockKey> execute(UnitOfWork uow, Void in) {
    return reservations.stockKeys(uow);
  }
}
