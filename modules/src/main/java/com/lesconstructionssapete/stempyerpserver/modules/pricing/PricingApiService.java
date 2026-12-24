package com.lesconstructionssapete.stempyerpserver.modules.pricing;

import java.time.LocalDate;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.lesconstructionssapete.stempyerpserver.modules.pricing.operations.FindDiscountLimitsOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.operations.FindReasonCodesOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.operations.FindLowestPricesOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.operations.FindRegularPricesOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.operations.ListReasonCodesOperation;
import com.lesconstructionssapete.stempyerpserver.modules.users.UsersApi;
import com.lesconstructionssapete.stempyerpserver.modules.users.UsersApi.RoleGrant;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** Implements PricingApi (orchestrator): runs in the caller's transaction. */
public class PricingApiService implements PricingApi {

  private final FindRegularPricesOperation findRegular;
  private final UsersApi users;
  private final FindDiscountLimitsOperation findLimits;
  private final FindReasonCodesOperation findReasons;
  private final FindLowestPricesOperation findLowest;
  private final ListReasonCodesOperation listReasons;

  PricingApiService(FindRegularPricesOperation findRegular, UsersApi users, FindDiscountLimitsOperation findLimits,
      FindReasonCodesOperation findReasons, FindLowestPricesOperation findLowest,
      ListReasonCodesOperation listReasons) {
    this.findRegular = findRegular;
    this.findLowest = findLowest;
    this.users = users;
    this.findLimits = findLimits;
    this.findReasons = findReasons;
    this.listReasons = listReasons;
  }

  @Override
  public Limits limits(UnitOfWork uow, long companyId, long userId) {
    List<RoleGrant> roles = users.roles(uow, companyId, userId);
    if (roles.stream().anyMatch(RoleGrant::allPermissions)) {
      return Limits.UNLIMITED;
    }
    return Limits.highest(findLimits.execute(uow,
        new FindDiscountLimitsOperation.Input(companyId, roles.stream().map(RoleGrant::roleId).toList())));
  }

  @Override
  public Map<String, Reason> reasons(UnitOfWork uow, long companyId, Collection<String> codes) {
    Map<String, Reason> out = new LinkedHashMap<>();
    findReasons.execute(uow, new FindReasonCodesOperation.Input(companyId, codes)).forEach(r -> out.put(r.code(),
        new Reason(r.code(), r.name(), r.kind(), r.isEnabled(), r.glAccountId())));
    return out;
  }

  @Override
  public List<Reason> enabledReasons(UnitOfWork uow, long companyId) {
    return listReasons.execute(uow, new ListReasonCodesOperation.Input(companyId)).stream()
        .map(r -> new Reason(r.code(), r.name(), r.kind(), r.isEnabled(), r.glAccountId())).toList();
  }

  @Override
  public Map<Long, Price> prices(UnitOfWork uow, long companyId, Collection<Long> productIds, LocalDate date) {
    Map<Long, Price> out = new LinkedHashMap<>();
    if (productIds.isEmpty()) {
      return out;
    }
    findRegular.execute(uow, new FindRegularPricesOperation.Input(companyId, productIds, date))
        .forEach((productId, r) -> out.put(productId, new Price(productId, r.unitPrice(), r.startsOn(),
            r.sourceType(), r.sourceId(), r.unitPrice())));
    return out;
  }

  @Override
  public Map<Long, Price> lowestPrices(UnitOfWork uow, long companyId, Collection<Long> productIds, LocalDate from,
      LocalDate to) {
    Map<Long, Price> out = new LinkedHashMap<>();
    if (productIds.isEmpty()) {
      return out;
    }
    findLowest.execute(uow, new FindLowestPricesOperation.Input(companyId, productIds, from, to))
        .forEach((productId, r) -> out.put(productId, new Price(productId, r.unitPrice(), r.startsOn(),
            r.sourceType(), r.sourceId(), r.unitPrice())));
    return out;
  }
}
