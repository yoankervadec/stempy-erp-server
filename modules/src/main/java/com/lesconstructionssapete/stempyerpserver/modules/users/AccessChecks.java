package com.lesconstructionssapete.stempyerpserver.modules.users;

import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import com.lesconstructionssapete.stempyerpserver.platform.error.ConflictException;
import com.lesconstructionssapete.stempyerpserver.platform.error.ForbiddenException;

/**
 * The rules every access change obeys (docs/ARCHITECTURE.md §16.15). Pure:
 * the orchestrators take the AccessSnapshots and call these inside the
 * change's transaction, so a refusal rolls the change back.
 *
 * <ul>
 * <li><b>No escalation.</b> You can only give what you hold yourself in the
 * request's company, and no change may give you, in any company, a
 * permission you didn't have.</li>
 * <li><b>No taking over a stronger account.</b> Changing another user's
 * account (password, name, enabled) needs users.user.manage and every
 * permission they hold, in every company they belong to: their password
 * is their permissions.</li>
 * <li><b>No lockout.</b> A change may not leave a company where someone could
 * manage access with nobody who can.</li>
 * </ul>
 */
public final class AccessChecks {

  private AccessChecks() {
  }

  /** 403 CANNOT_GRANT unless {@code held} contains everything {@code given}. */
  public static void requireHeld(Set<String> held, Set<String> given) {
    Set<String> missing = new TreeSet<>(given);
    missing.removeAll(held);
    if (!missing.isEmpty()) {
      throw new ForbiddenException("CANNOT_GRANT",
          "You can only give permissions you hold yourself; you don't hold: " + String.join(", ", missing))
          .param("permissions", String.join(", ", missing));
    }
  }

  /** 403 CANNOT_GRANT if the change gave the acting user a permission, in any company of the snapshots. */
  public static void requireNoSelfGain(AccessSnapshot before, AccessSnapshot after, long actingUserId) {
    for (Long company : after.byCompany().keySet()) {
      Set<String> gained = new TreeSet<>(after.of(company, actingUserId));
      gained.removeAll(before.of(company, actingUserId));
      if (!gained.isEmpty()) {
        throw new ForbiddenException("CANNOT_GRANT",
            "This change would give you permissions you don't hold in company " + company + ": "
                + String.join(", ", gained))
            .param("permissions", String.join(", ", gained));
      }
    }
  }

  /**
   * 403 CANNOT_MANAGE_USER unless the acting user holds users.user.manage and
   * everything the account holds, in each company the account belongs to.
   *
   * @param accountGrants company -> what the account's roles and overrides give there, whether or not
   *                      the membership is enabled now
   * @param actor         taken over at least those companies
   */
  public static void requireCanManageAccount(Map<Long, Set<String>> accountGrants, AccessSnapshot actor,
      long actingUserId) {
    for (Map.Entry<Long, Set<String>> e : accountGrants.entrySet()) {
      Set<String> held = actor.of(e.getKey(), actingUserId);
      if (!held.contains(UserAccountService.MANAGE) || !held.containsAll(e.getValue())) {
        throw new ForbiddenException("CANNOT_MANAGE_USER",
            "This user has access in company " + e.getKey()
                + " beyond yours there: only someone holding all of it (and " + UserAccountService.MANAGE
                + ") can change their account")
            .param("company", e.getKey());
      }
    }
  }

  /** 409 LAST_ACCESS_MANAGER if a company of the snapshots had someone who can manage access and now has nobody. */
  public static void requireManagerRemains(AccessSnapshot before, AccessSnapshot after) {
    for (Long company : before.byCompany().keySet()) {
      if (before.holders(company, MembershipService.MANAGE) > 0 && after.holders(company, MembershipService.MANAGE) == 0) {
        throw new ConflictException("LAST_ACCESS_MANAGER",
            "This change would leave company " + company + " with nobody who can manage access ("
                + MembershipService.MANAGE + ")")
            .param("company", company);
      }
    }
  }
}
