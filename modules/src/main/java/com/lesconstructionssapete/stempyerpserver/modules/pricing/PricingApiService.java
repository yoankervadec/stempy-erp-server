package com.lesconstructionssapete.stempyerpserver.modules.pricing;

import java.time.LocalDate;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.modules.pricing.PricingApi.Limits;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.PricingApi.ReasonKind;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.operations.FindDiscountLimitsOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.operations.FindReasonCodesOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.operations.FindRegularPricesOperation;
import com.lesconstructionssapete.stempyerpserver.modules.users.UsersApi.RoleGrant;
import com.lesconstructionssapete.stempyerpserver.modules.users.UsersApi;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** Implements PricingApi (orchestrator): runs in the caller's transaction. */
public class PricingApiService implements PricingApi {

  private final FindRegularPricesOperation findRegular;
  private final UsersApi users;
  private final FindDiscountLimitsOperation findLimits;
  private final FindReasonCodesOperation findReasons;

  PricingApiService(FindRegularPricesOperation findRegular, UsersApi users, FindDiscountLimitsOperation findLimits,
      FindReasonCodesOperation findReasons) {
    this.findRegular = findRegular;
    this.users = users;
    this.findLimits = findLimits;
    this.findReasons = findReasons;
  }

  @Override
  public Limits limits(UnitOfWork uow, long companyId, long userId) {
    List<RoleGrant> roles = users.roles(uow, companyId, userId);
    if (roles.stream().anyMatch(RoleGrant::allPermissions)) {
      return Limits.UNLIMITED;
    }
    return Limits.highest(findLimits.execute(uow, roles.stream().map(RoleGrant::roleId).toList()));
  }

  @Override
  public Optional<Approver> approver(UnitOfWork uow, long companyId, String userNo, String pin) {
    return users.approver(uow, companyId, userNo, pin)
        .map(a -> new Approver(a.userId(), a.userNo(), a.name(), limits(uow, companyId, a.userId())));
  }

  @Override
  public Map<String, Reason> reasons(UnitOfWork uow, long companyId, Collection<String> codes) {
    Map<String, Reason> out = new LinkedHashMap<>();
    findReasons.execute(uow, new FindReasonCodesOperation.Input(companyId, codes)).forEach(r -> out.put(r.code(),
        new Reason(r.code(), r.name(), ReasonKind.valueOf(r.kind()), r.isEnabled())));
    return out;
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
}
