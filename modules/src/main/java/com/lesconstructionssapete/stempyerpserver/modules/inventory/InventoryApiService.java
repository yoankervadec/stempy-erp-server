package com.lesconstructionssapete.stempyerpserver.modules.inventory;

import java.util.Collection;
import java.util.Map;

import com.lesconstructionssapete.stempyerpserver.modules.inventory.operations.FindSitesOperation;

import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;

/** InventoryApi as published: posting (§30.4), availability (§30.5, §30.6) and sites. */
class InventoryApiService implements InventoryApi {

  private final InventoryPostingService posting;
  private final AvailabilityService availability;
  private final FindSitesOperation findSites;

  InventoryApiService(InventoryPostingService posting, AvailabilityService availability,
      FindSitesOperation findSites) {
    this.posting = posting;
    this.availability = availability;
    this.findSites = findSites;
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

  @Override
  public Map<Long, SiteInfo> sites(UnitOfWork uow, long companyId, Collection<Long> siteIds) {
    return siteIds.isEmpty() ? Map.of()
        : findSites.execute(uow, new FindSitesOperation.Input(companyId, siteIds));
  }
}
