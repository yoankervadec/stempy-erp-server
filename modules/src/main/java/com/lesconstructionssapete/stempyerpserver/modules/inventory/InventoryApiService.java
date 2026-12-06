package com.lesconstructionssapete.stempyerpserver.modules.inventory;

import java.util.Collection;

import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;

/** InventoryApi as published: posting (§30.4) and availability (§30.5, §30.6). */
class InventoryApiService implements InventoryApi {

  private final InventoryPostingService posting;
  private final AvailabilityService availability;

  InventoryApiService(InventoryPostingService posting, AvailabilityService availability) {
    this.posting = posting;
    this.availability = availability;
  }

  @Override
  public PostingResult post(UnitOfWork uow, RequestContext rc, PostingRequest request) {
    return posting.post(uow, rc, request);
  }

  @Override
  public void recordJournalEntry(UnitOfWork uow, long companyId, Collection<Long> entryIds, long journalEntryId) {
    posting.recordJournalEntry(uow, companyId, entryIds, journalEntryId);
  }

  @Override
  public Availability availability(UnitOfWork uow, RequestContext rc, AvailabilityRequest request) {
    return availability.availability(uow, rc, request);
  }
}
