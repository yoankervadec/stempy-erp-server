package com.lesconstructionssapete.stempyerpserver.modules.inventory;

import java.util.Map;

import com.lesconstructionssapete.stempyerpserver.modules.common.AddressRules;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.operations.FindLocationOperation;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.operations.SiteInUseOperation;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.error.Validation;
import com.lesconstructionssapete.stempyerpserver.platform.web.RecordRules;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;

/**
 * The sites' RecordRules (docs/ARCHITECTURE.md §30.3): a Canadian address has
 * a real province and postal code (AddressRules), the default location is an
 * enabled location of this very site, and a site something still points at
 * (its locations, a product replenished at it or from it) can't be deleted:
 * delete those first, or disable the site.
 */
public class SiteService implements RecordRules {

  private final FindLocationOperation findLocation;
  private final SiteInUseOperation inUse;

  SiteService(FindLocationOperation findLocation, SiteInUseOperation inUse) {
    this.findLocation = findLocation;
    this.inUse = inUse;
  }

  @Override
  public boolean canDelete(UnitOfWork uow, RequestContext rc, Map<String, Object> row) {
    return !(row.get(Site.DEF.id().name()) instanceof Number id)
        || !inUse.execute(uow, new SiteInUseOperation.Input(rc.companyId(), id.longValue()));
  }

  @Override
  public void validateWrite(UnitOfWork uow, RequestContext rc, Map<String, Object> record, Validation v) {
    AddressRules.check((String) record.get(Site.COUNTRY_CODE.name()),
        (String) record.get(Site.PROVINCE_CODE.name()),
        (String) record.get(Site.POSTAL_CODE.name()), Site.PROVINCE_CODE.name(), Site.POSTAL_CODE.name(), v);

    String field = Site.DEFAULT_LOCATION_ID.name();
    if (!(record.get(field) instanceof Number locationId)) {
      return;
    }
    // A new site has no locations yet; an unknown id is the generic INVALID_REFERENCE.
    Object siteId = record.get(Site.DEF.id().name());
    findLocation.execute(uow, new FindLocationOperation.Input(rc.companyId(), locationId.longValue()))
        .ifPresent(location -> {
          if (!(siteId instanceof Number id) || location.siteId() != id.longValue()) {
            v.add(field, "LOCATION_OF_ANOTHER_SITE", "must be a location of this site");
          } else if (!location.isEnabled()) {
            v.add(field, "LOCATION_DISABLED", "is disabled");
          }
        });
  }
}
