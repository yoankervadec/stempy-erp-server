package com.lesconstructionssapete.stempyerpserver.modules.inventory.operations;

import java.util.List;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.Allocation.Key;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.ReservationRepository;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.ReservationRepository.LockedDemand;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.ReservationRepository.ReservationRow;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/**
 * What the allocation job decides from at a (product, location) whose
 * balance it has locked (§30.5): the demand lines it could lock (a document
 * being saved holds the others), every demand line there, and the
 * reservations of stock on hand there, locked.
 */
public class LoadAllocationOperation implements Operation<LoadAllocationOperation.Input, LoadAllocationOperation.Output> {

  public record Input(long productId, long locationId) {
  }

  /**
   * @param locked       the lines it locked, oldest order first
   * @param all          every line there, oldest order first
   * @param reservations the reservations of stock on hand there
   */
  public record Output(List<LockedDemand> locked, List<Key> all, List<ReservationRow> reservations) {
  }

  private final ReservationRepository repository;

  public LoadAllocationOperation(ReservationRepository repository) {
    this.repository = repository;
  }

  @Override
  public Output execute(UnitOfWork uow, Input in) {
    List<LockedDemand> locked = repository.lockDemands(uow, in.productId(), in.locationId());
    List<ReservationRow> held = repository.onHandReservations(uow, in.productId(), in.locationId());
    // a plain read after the locks, so its snapshot is no older than them
    List<Key> all = repository.demandKeys(uow, in.productId(), in.locationId());
    return new Output(locked, all, held);
  }
}
