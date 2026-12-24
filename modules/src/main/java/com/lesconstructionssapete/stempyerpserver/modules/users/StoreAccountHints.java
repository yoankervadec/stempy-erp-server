package com.lesconstructionssapete.stempyerpserver.modules.users;

import java.util.List;
import java.util.Map;

import com.lesconstructionssapete.stempyerpserver.modules.users.UsersApi.StoreAccountLookup;
import com.lesconstructionssapete.stempyerpserver.modules.users.dto.CompanySummary;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/**
 * Marks the companies where a user is a store account, in the sign-in and
 * session answers (docs/ARCHITECTURE.md §36.6). Store accounts belong to
 * devices, a later module, which gives its lookup at startup
 * (UsersApi.storeAccounts); without it no company is marked.
 */
final class StoreAccountHints {

  private volatile StoreAccountLookup lookup = (uow, userId) -> Map.of();

  void use(StoreAccountLookup lookup) {
    this.lookup = lookup;
  }

  List<CompanySummary> mark(UnitOfWork uow, long userId, List<CompanySummary> companies) {
    Map<Long, Long> sites = lookup.sitesByCompany(uow, userId);
    return sites.isEmpty() ? companies : companies.stream()
        .map(c -> sites.containsKey(c.id()) ? c.withStoreAccount(sites.get(c.id())) : c).toList();
  }
}
