package com.lesconstructionssapete.stempyerpserver.modules.inventory;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryJournalRepository.CategoryAccounts;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryJournalRepository.PostingSetup;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.operations.FindLocationsOperation;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.operations.FindSitesOperation;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.operations.ListSellableLocationsOperation;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.operations.LoadPostingSetupOperation;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;

/**
 * InventoryApi as published: posting (§30.4), reservations and availability
 * (§30.5, §30.6), sites, locations and accounts.
 */
class InventoryApiService implements InventoryApi {

  private final InventoryPostingService posting;
  private final ReservationService reservations;
  private final AvailabilityService availability;
  private final FindSitesOperation findSites;
  private final FindLocationsOperation findLocations;
  private final LoadPostingSetupOperation loadSetup;
  private final ListSellableLocationsOperation listSellable;

  InventoryApiService(InventoryPostingService posting, ReservationService reservations,
      AvailabilityService availability,
      FindSitesOperation findSites, FindLocationsOperation findLocations, LoadPostingSetupOperation loadSetup,
      ListSellableLocationsOperation listSellable) {
    this.posting = posting;
    this.reservations = reservations;
    this.availability = availability;
    this.findSites = findSites;
    this.findLocations = findLocations;
    this.loadSetup = loadSetup;
    this.listSellable = listSellable;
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

  @Override
  public Map<Long, LocationInfo> locations(UnitOfWork uow, long companyId, Collection<Long> locationIds) {
    return locationIds.isEmpty() ? Map.of()
        : findLocations.execute(uow, new FindLocationsOperation.Input(companyId, locationIds));
  }

  @Override
  public List<SellableLocation> sellableLocations(UnitOfWork uow, long companyId, long siteId) {
    return listSellable.execute(uow, new ListSellableLocationsOperation.Input(companyId, siteId));
  }

  @Override
  public Map<Long, StockAccounts> stockAccounts(UnitOfWork uow, long companyId,
      Collection<Long> productCategoryIds) {
    PostingSetup setup = productCategoryIds.isEmpty() ? null : loadSetup.execute(uow, companyId).orElse(null);
    Map<Long, StockAccounts> out = new LinkedHashMap<>();
    for (Long category : productCategoryIds) {
      if (setup == null) {
        out.put(category, new StockAccounts(null, null));
        continue;
      }
      CategoryAccounts c = setup.byCategory().get(category);
      out.put(category, new StockAccounts(
          c != null && c.inventoryAccountId() != null ? c.inventoryAccountId() : setup.inventoryAccountId(),
          c != null && c.cogsAccountId() != null ? c.cogsAccountId() : setup.cogsAccountId()));
    }
    return out;
  }

  @Override
  public void demand(UnitOfWork uow, RequestContext rc, DemandRequest request) {
    reservations.demand(uow, rc, request);
  }

  @Override
  public void release(UnitOfWork uow, RequestContext rc, String demandType, long demandId) {
    reservations.release(uow, rc, demandType, demandId);
  }

  @Override
  public List<LineDemand> demandLines(UnitOfWork uow, long companyId, String demandType, long demandId) {
    return reservations.demandLines(uow, companyId, demandType, demandId);
  }
}
