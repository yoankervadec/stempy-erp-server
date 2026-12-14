package com.lesconstructionssapete.stempyerpserver.modules.pos;

import java.util.List;
import java.util.Map;
import java.util.Set;

import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryApi;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryApi.SiteInfo;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.customers.CustomersApi;
import com.lesconstructionssapete.stempyerpserver.modules.staff.StaffApi;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.error.Validation;
import com.lesconstructionssapete.stempyerpserver.platform.web.RecordRules;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;

/**
 * A store's rules (docs/ARCHITECTURE.md §33.2):
 * <ul>
 * <li>on create, its site is a store (siteId: NOT_A_STORE) with a default
 * location, where cash and carry stock leaves from (siteId:
 * SITE_WITHOUT_DEFAULT_LOCATION); one store per site is the field's unique
 * key (ALREADY_EXISTS), and the site never changes;</li>
 * <li>its walk-in customer is enabled (walkInCustomerId:
 * CUSTOMER_DISABLED);</li>
 * <li>its default sales staff is enabled (defaultSalesStaffId:
 * SALES_STAFF_DISABLED).</li>
 * </ul>
 * An unknown id is INVALID_REFERENCE, from the generic checks.
 */
class PosStoreRules implements RecordRules {

  private final InventoryApi inventory;
  private final CustomersApi customers;
  private final StaffApi staff;

  PosStoreRules(InventoryApi inventory, CustomersApi customers, StaffApi staff) {
    this.inventory = inventory;
    this.customers = customers;
    this.staff = staff;
  }

  @Override
  public void validateWrite(UnitOfWork uow, RequestContext rc, Map<String, Object> record, Validation v) {
    String siteField = PosStore.SITE_ID.name();
    if (record.get("id") == null && record.get(siteField) instanceof Long siteId) {
      SiteInfo site = inventory.sites(uow, rc.companyId(), Set.of(siteId)).get(siteId);
      if (site != null && !site.isStore()) {
        v.add(siteField, "NOT_A_STORE", "is a " + site.kind() + " site, not a store",
            Validation.params("kind", site.kind()));
      } else if (site != null && site.defaultLocationId() == null) {
        v.add(siteField, "SITE_WITHOUT_DEFAULT_LOCATION", "site " + site.code()
            + " has no default location: its registers would not know where stock leaves from",
            Validation.params("code", site.code()));
      }
    }
    String customerField = PosStore.WALK_IN_CUSTOMER_ID.name();
    if (record.get(customerField) instanceof Long customerId) {
      customers.customer(uow, rc.companyId(), customerId).filter(c -> !c.isEnabled())
          .ifPresent(c -> v.add(customerField, "CUSTOMER_DISABLED", "customer " + c.customerNo() + " is disabled",
              Validation.params("customerNo", c.customerNo())));
    }
    String staffField = PosStore.DEFAULT_SALES_STAFF_ID.name();
    if (record.get(staffField) instanceof Long employeeId) {
      StaffApi.Employee e = staff.employees(uow, rc.companyId(), List.of(employeeId)).get(employeeId);
      if (e != null && !e.isEnabled()) {
        v.add(staffField, "SALES_STAFF_DISABLED", "sales staff " + e.employeeNo() + " is disabled",
            Validation.params("code", e.employeeNo()));
      }
    }
  }
}
