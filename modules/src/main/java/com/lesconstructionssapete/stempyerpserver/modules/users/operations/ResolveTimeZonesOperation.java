package com.lesconstructionssapete.stempyerpserver.modules.users.operations;

import java.time.ZoneId;
import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.users.UserAccountRepository;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.security.CompanyAccess.Zones;
import com.lesconstructionssapete.stempyerpserver.shared.TimeZones;

/**
 * The company's time zone and the one a user sees moments in: their own,
 * else the company's (docs/ARCHITECTURE.md §23.15 C13). Empty when the user
 * or the company doesn't exist. A stored id the JDK no longer knows (edited
 * with SQL) falls back to the company's, then to the default.
 */
public class ResolveTimeZonesOperation implements Operation<ResolveTimeZonesOperation.Input, Optional<Zones>> {

  public record Input(long userId, long companyId) {
  }

  private final UserAccountRepository accounts;

  public ResolveTimeZonesOperation(UserAccountRepository accounts) {
    this.accounts = accounts;
  }

  @Override
  public Optional<Zones> execute(UnitOfWork uow, Input in) {
    return accounts.findTimeZones(uow, in.userId(), in.companyId()).map(ids -> {
      ZoneId company = zone(ids.company()).orElse(ZoneId.of(TimeZones.DEFAULT));
      return new Zones(company, zone(ids.user()).orElse(company));
    });
  }

  private static Optional<ZoneId> zone(String id) {
    return TimeZones.isRegion(id) ? Optional.of(ZoneId.of(id)) : Optional.empty();
  }
}
