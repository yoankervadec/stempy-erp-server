package com.lesconstructionssapete.stempyerpserver.modules.staff;

import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryApi;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryApi.SiteInfo;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.error.Validation;
import com.lesconstructionssapete.stempyerpserver.platform.web.DocumentRules;
import com.lesconstructionssapete.stempyerpserver.platform.web.Draft;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;

/**
 * An employee's rules (docs/ARCHITECTURE.md §37): the home store and every
 * store listed are STORE sites (NOT_A_STORE), each listed once
 * (DUPLICATE_STORE), the home store not among them (HOME_STORE_LISTED). A
 * site that doesn't exist is left to the reference check.
 */
class EmployeeRules implements DocumentRules {

  static final String STORES = Employee.STORES_REL.name();

  private final InventoryApi inventory;

  EmployeeRules(InventoryApi inventory) {
    this.inventory = inventory;
  }

  @Override
  public void validate(UnitOfWork uow, RequestContext rc, Draft draft, Validation v) {
    String site = EmployeeSite.SITE_ID.name();
    Object home = draft.get(Employee.HOME_SITE_ID.name());
    Set<Long> ids = new LinkedHashSet<>();
    if (home instanceof Long id) {
      ids.add(id);
    }
    for (int i = 0; i < draft.size(STORES); i++) {
      if (draft.get(STORES, i, site) instanceof Long id) {
        ids.add(id);
      }
    }
    Map<Long, SiteInfo> sites = ids.isEmpty() ? Map.of() : inventory.sites(uow, rc.companyId(), ids);
    if (home instanceof Long id) {
      notAStore(v, Employee.HOME_SITE_ID.name(), sites.get(id));
    }
    Set<Object> seen = new HashSet<>();
    for (int i = 0; i < draft.size(STORES); i++) {
      String at = STORES + "[" + i + "]." + site;
      Object id = draft.get(STORES, i, site);
      if (id == null) {
        continue;
      }
      if (Objects.equals(id, home)) {
        v.add(at, "HOME_STORE_LISTED", "is the home store already");
      } else if (!seen.add(id)) {
        v.add(at, "DUPLICATE_STORE", "is listed already");
      } else {
        notAStore(v, at, sites.get(id));
      }
    }
  }

  private static void notAStore(Validation v, String path, SiteInfo site) {
    if (site != null && !site.isStore()) {
      v.add(path, "NOT_A_STORE", "is a " + site.kind() + " site, not a store", Validation.params("kind", site.kind()));
    }
  }
}
