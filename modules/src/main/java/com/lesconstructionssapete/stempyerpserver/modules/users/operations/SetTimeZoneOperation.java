package com.lesconstructionssapete.stempyerpserver.modules.users.operations;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.users.UserAccountRepository;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditEntry;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditLog;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.error.ResourceNotFoundException;
import com.lesconstructionssapete.stempyerpserver.platform.write.EntityChanged.FieldChange;
import com.lesconstructionssapete.stempyerpserver.platform.security.SystemActor;

/**
 * Sets the time zone a user chose for themselves (null: follow each
 * company's), §23.15 C13. Audited as UPDATED on entity "user" (install-wide),
 * field "timeZone", when it changes. The caller checked the id (TimeZones).
 */
public class SetTimeZoneOperation implements Operation<SetTimeZoneOperation.Input, Void> {

  /** @param timeZone null clears the choice */
  public record Input(long userId, String timeZone, String requestId, Instant now) {
  }

  private final UserAccountRepository accounts;
  private final AuditLog audit;

  public SetTimeZoneOperation(UserAccountRepository accounts, AuditLog audit) {
    this.accounts = accounts;
    this.audit = audit;
  }

  @Override
  public Void execute(UnitOfWork uow, Input in) {
    String before = accounts.findTimeZoneForUpdate(uow, in.userId())
        .orElseThrow(() -> new ResourceNotFoundException("USER_NOT_FOUND", "No user " + in.userId())
            .param("user", in.userId()))
        .orElse(null);
    if (Objects.equals(before, in.timeZone())) {
      return null;
    }
    accounts.setTimeZone(uow, in.userId(), in.timeZone(), in.now());
    audit.record(uow, new AuditEntry("user", in.userId(), SystemActor.COMPANY_ID, AuditEntry.UPDATED, in.userId(), in.requestId(),
        in.now(), Map.of("timeZone", new FieldChange(before, in.timeZone()))));
    return null;
  }
}
