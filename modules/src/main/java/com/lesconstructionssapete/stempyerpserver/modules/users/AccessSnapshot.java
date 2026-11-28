package com.lesconstructionssapete.stempyerpserver.modules.users;

import java.util.Map;
import java.util.Set;

/**
 * Who can do what, right now, in some companies: the effective permissions
 * of every user who can work there (enabled membership, enabled user). Taken
 * before and after an access change, in its transaction, so AccessChecks can
 * compare them.
 *
 * @param byCompany company id -> user id -> effective permissions
 */
public record AccessSnapshot(Map<Long, Map<Long, Set<String>>> byCompany) {

  public AccessSnapshot {
    byCompany = Map.copyOf(byCompany);
  }

  /** The user's permissions in the company; empty if they can't work there (or it wasn't taken). */
  public Set<String> of(long companyId, long userId) {
    return byCompany.getOrDefault(companyId, Map.of()).getOrDefault(userId, Set.of());
  }

  /** How many users who can work in the company hold the permission. */
  public long holders(long companyId, String permission) {
    return byCompany.getOrDefault(companyId, Map.of()).values().stream().filter(p -> p.contains(permission)).count();
  }
}
