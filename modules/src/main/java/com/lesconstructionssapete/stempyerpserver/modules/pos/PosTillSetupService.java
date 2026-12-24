package com.lesconstructionssapete.stempyerpserver.modules.pos;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import com.lesconstructionssapete.stempyerpserver.modules.company.CompanyApi;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryApi;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryApi.SellableLocation;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.customers.CustomersApi;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.customers.CustomersApi.CustomerMatch;
import com.lesconstructionssapete.stempyerpserver.modules.pos.DrawerViews.EmployeeRef;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosSessionRepository.PosOptions;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosSessionRepository.TillRegister;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosSessionRepository.TillTender;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.FindPriceAdjustmentDaysOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.FindReturnDaysOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.ListTillTendersOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.LoadPosOptionsOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.PricingApi;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.PricingApi.ReasonKind;
import com.lesconstructionssapete.stempyerpserver.modules.staff.StaffApi;
import com.lesconstructionssapete.stempyerpserver.modules.tax.TaxApi;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWorkFactory;
import com.lesconstructionssapete.stempyerpserver.platform.error.Validation;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;

/**
 * What a till reads to work (docs/ARCHITECTURE.md §33.15 step 9g), on
 * pos.sale.make alone, so a store account needs no back-office permission:
 * its setup (payment buttons, reasons, the store's settings, the pickers'
 * lists) and the customer search. The caller (PosTillSetupController)
 * checked the permission. Only what a cashier acts on is shown: no account,
 * no credit limit, no address.
 */
public class PosTillSetupService {

  static final int MIN_SEARCH = 2;
  static final int MAX_SEARCH = 100;

  private final UnitOfWorkFactory uowFactory;
  private final TillService tills;
  private final CompanyApi company;
  private final PricingApi pricing;
  private final StaffApi staff;
  private final TaxApi taxes;
  private final InventoryApi inventory;
  private final CustomersApi customers;
  private final ListTillTendersOperation listTenders;
  private final LoadPosOptionsOperation loadOptions;
  private final FindReturnDaysOperation findReturnDays;
  private final FindPriceAdjustmentDaysOperation findAdjustmentDays;
  private final CardTerminalMode cardTerminal;

  public PosTillSetupService(UnitOfWorkFactory uowFactory, TillService tills, CompanyApi company, PricingApi pricing,
      StaffApi staff, TaxApi taxes, InventoryApi inventory, CustomersApi customers,
      ListTillTendersOperation listTenders, LoadPosOptionsOperation loadOptions,
      FindReturnDaysOperation findReturnDays, FindPriceAdjustmentDaysOperation findAdjustmentDays,
      CardTerminalMode cardTerminal) {
    this.cardTerminal = cardTerminal;
    this.uowFactory = uowFactory;
    this.tills = tills;
    this.company = company;
    this.pricing = pricing;
    this.staff = staff;
    this.taxes = taxes;
    this.inventory = inventory;
    this.customers = customers;
    this.listTenders = listTenders;
    this.loadOptions = loadOptions;
    this.findReturnDays = findReturnDays;
    this.findAdjustmentDays = findAdjustmentDays;
  }

  /**
   * @param tenderTypes      enabled, in their buttons' order
   * @param reasonCodes      enabled, by kind then code
   * @param salesStaff       the enabled employees who may work at the store, by name
   * @param taxExemptions    enabled, by code
   * @param sellableLocations where an order line's goods may come from: the store's, by code
   */
  public record TillSetup(StoreView store, CurrencyView currency, Settings settings, List<TillTender> tenderTypes,
      List<ReasonView> reasonCodes, List<EmployeeRef> salesStaff, List<ExemptionView> taxExemptions,
      List<SellableLocation> sellableLocations) {
  }

  /** The register's store. */
  public record StoreView(long id, String code, String name, long siteId, long walkInCustomerId) {
  }

  /** The company's base currency, every cart's; id null when it has no currencies row. */
  public record CurrencyView(Long id, String code) {
  }

  /**
   * What the store and the POS setup let a cashier do.
   *
   * @param chequeLimit           null: none
   * @param minimumDepositPercent of a customer order's total
   * @param cardTerminal          NONE: the cashier records a card's approval; else the server gets it
   */
  public record Settings(int returnDays, int priceAdjustmentDays, BigDecimal chequeLimit,
      BigDecimal minimumDepositPercent, boolean orderChangesAnyStore, CardTerminalMode cardTerminal) {
  }

  public record ReasonView(String code, String name, ReasonKind kind) {
  }

  public record ExemptionView(String code, String name, boolean numberRequired) {
  }

  /** GET /pos/till-setup: 409 NOT_A_REGISTER on a workstation without one. */
  public TillSetup setup(RequestContext rc, String deviceKey) {
    return uowFactory.executeReadOnly(uow -> {
      TillRegister r = tills.till(uow, rc, deviceKey, false).register();
      long companyId = rc.companyId();
      return new TillSetup(new StoreView(r.storeId(), r.storeCode(), r.storeName(), r.storeSiteId(),
          r.walkInCustomerId()),
          new CurrencyView(company.baseCurrencyId(uow, companyId).orElse(null),
              company.baseCurrency(uow, companyId).getCurrencyCode()),
          settings(uow, companyId, r),
          listTenders.execute(uow, new ListTillTendersOperation.Input(companyId)),
          pricing.enabledReasons(uow, companyId).stream().map(x -> new ReasonView(x.code(), x.name(), x.kind()))
              .toList(),
          staff.employeesAt(uow, companyId, r.storeSiteId()).stream()
              .map(e -> new EmployeeRef(e.id(), e.employeeNo(), e.name())).toList(),
          taxes.enabledExemptions(uow, companyId).stream()
              .map(e -> new ExemptionView(e.code(), e.name(), e.numberRequired())).toList(),
          inventory.sellableLocations(uow, companyId, r.storeSiteId()));
    });
  }

  private Settings settings(UnitOfWork uow, long companyId, TillRegister r) {
    PosOptions options = loadOptions.execute(uow, new LoadPosOptionsOperation.Input(companyId));
    return new Settings(
        findReturnDays.execute(uow, new FindReturnDaysOperation.Input(companyId, r.storeId())).orElse(0),
        findAdjustmentDays.execute(uow, new FindPriceAdjustmentDaysOperation.Input(companyId, r.storeId())).orElse(0),
        DrawerViews.money(r.chequeLimit()), r.minimumDepositPercent(), options.orderChangesAnyStore(),
        cardTerminal);
  }

  /**
   * GET /pos/customers?search=&limit=: enabled customers by number, name or
   * phone (CustomersApi.search). 422 search: REQUIRED, TOO_SHORT, TOO_LONG.
   */
  public Map<String, List<CustomerMatch>> customers(RequestContext rc, String search, int limit) {
    tills.employee(rc);
    Validation v = Validation.check().required("search", search).maxLength("search", search, MAX_SEARCH);
    if (search != null && !search.isBlank() && search.strip().length() < MIN_SEARCH) {
      v.add("search", "TOO_SHORT", "must be at least " + MIN_SEARCH + " characters",
          Validation.params("min", MIN_SEARCH));
    }
    v.throwIfInvalid();
    return Map.of("data", uowFactory.executeReadOnly(uow -> customers.search(uow, rc.companyId(), search, limit)));
  }
}
