package com.lesconstructionssapete.stempyerpserver.modules.inventory;

import java.util.HashMap;
import java.util.Map;

import com.lesconstructionssapete.stempyerpserver.modules.inventory.operations.IsDefaultLocationOperation;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.operations.LocationHasEntriesOperation;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.error.Validation;
import com.lesconstructionssapete.stempyerpserver.platform.web.RecordRules;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;

/**
 * The locations' RecordRules (docs/ARCHITECTURE.md §30.3):
 * <ul>
 * <li>a create that leaves isSellable out gets its purpose's default (STOCK
 * and DISPLAY sellable), and a DEFECTIVE location left without a negative
 * policy blocks negative stock;</li>
 * <li>DEFECTIVE and RECEIVING locations are never sellable;</li>
 * <li>a site's default location can be neither disabled nor deleted;</li>
 * <li>a location where stock has moved can't be deleted: its entries name
 * it (disable it instead).</li>
 * </ul>
 */
public class LocationService implements RecordRules {

  private final IsDefaultLocationOperation isDefault;
  private final LocationHasEntriesOperation hasEntries;

  LocationService(IsDefaultLocationOperation isDefault, LocationHasEntriesOperation hasEntries) {
    this.isDefault = isDefault;
    this.hasEntries = hasEntries;
  }

  @Override
  public Map<String, Object> assignOnCreate(UnitOfWork uow, RequestContext rc, Map<String, Object> record) {
    LocationPurpose purpose = purpose(record);
    if (purpose == null) {
      return Map.of(); // REQUIRED, from the field's own check
    }
    Map<String, Object> out = new HashMap<>();
    out.put(Location.IS_SELLABLE.name(), purpose.maySell());
    if (purpose == LocationPurpose.DEFECTIVE) {
      out.put(Location.NEGATIVE_POLICY.name(), NegativeStockPolicy.BLOCK.name());
    }
    return out; // keys the body set are kept as sent
  }

  @Override
  public boolean canDelete(UnitOfWork uow, RequestContext rc, Map<String, Object> row) {
    return !(row.get(Location.DEF.id().name()) instanceof Number id)
        || !isDefault(uow, rc, id)
            && !hasEntries.execute(uow, new LocationHasEntriesOperation.Input(rc.companyId(), id.longValue()));
  }

  @Override
  public void validateWrite(UnitOfWork uow, RequestContext rc, Map<String, Object> record, Validation v) {
    LocationPurpose purpose = purpose(record);
    if (purpose != null && !purpose.maySell() && Boolean.TRUE.equals(record.get(Location.IS_SELLABLE.name()))) {
      v.add(Location.IS_SELLABLE.name(), "PURPOSE_NOT_SELLABLE", "a " + purpose + " location is never sellable",
          Validation.params("purpose", purpose.name()));
    }
    if (Boolean.FALSE.equals(record.get(Location.IS_ENABLED.name()))
        && record.get(Location.DEF.id().name()) instanceof Number id && isDefault(uow, rc, id)) {
      v.add(Location.IS_ENABLED.name(), "DEFAULT_LOCATION", "is its site's default location");
    }
  }

  private boolean isDefault(UnitOfWork uow, RequestContext rc, Number id) {
    return isDefault.execute(uow, new IsDefaultLocationOperation.Input(rc.companyId(), id.longValue()));
  }

  private static LocationPurpose purpose(Map<String, Object> record) {
    Object value = record.get(Location.PURPOSE.name());
    if (value == null) {
      return null;
    }
    try {
      return LocationPurpose.valueOf(String.valueOf(value));
    } catch (IllegalArgumentException e) {
      return null; // INVALID_VALUE, from the field's own check
    }
  }
}
