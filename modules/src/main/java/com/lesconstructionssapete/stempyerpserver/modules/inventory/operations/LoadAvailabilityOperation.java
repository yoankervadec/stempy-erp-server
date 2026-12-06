package com.lesconstructionssapete.stempyerpserver.modules.inventory.operations;

import java.util.Collection;
import java.util.List;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryRepository;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryRepository.ProductSiteRow;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryRepository.SiteRow;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryRepository.SiteStock;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/**
 * What availability and the ETA read of some products (§30.5, §30.6), without
 * locks: the company's sites, the products' stock per site, their product
 * sites.
 */
public class LoadAvailabilityOperation implements Operation<LoadAvailabilityOperation.Input,
    LoadAvailabilityOperation.Loaded> {

  public record Input(long companyId, Collection<Long> productIds) {
  }

  /** @param sites by code */
  public record Loaded(List<SiteRow> sites, List<SiteStock> stock, List<ProductSiteRow> productSites) {
  }

  private final InventoryRepository repository;

  public LoadAvailabilityOperation(InventoryRepository repository) {
    this.repository = repository;
  }

  @Override
  public Loaded execute(UnitOfWork uow, Input in) {
    return new Loaded(repository.sites(uow, in.companyId()),
        repository.siteStock(uow, in.companyId(), in.productIds()),
        repository.productSites(uow, in.companyId(), in.productIds()));
  }
}
