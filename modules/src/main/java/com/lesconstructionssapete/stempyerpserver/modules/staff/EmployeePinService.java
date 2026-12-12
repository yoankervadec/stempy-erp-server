package com.lesconstructionssapete.stempyerpserver.modules.staff;

import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.regex.Pattern;

import com.fasterxml.jackson.databind.JsonNode;
import com.lesconstructionssapete.stempyerpserver.modules.staff.operations.SetEmployeePinOperation;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWorkFactory;
import com.lesconstructionssapete.stempyerpserver.platform.error.Validation;
import com.lesconstructionssapete.stempyerpserver.platform.security.PasswordHasher;
import com.lesconstructionssapete.stempyerpserver.platform.security.PermissionChecker;
import com.lesconstructionssapete.stempyerpserver.platform.web.FormFields;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;

/**
 * ORCHESTRATOR for an employee's PIN (docs/ARCHITECTURE.md §37.2), set by
 * whoever holds staff.employee.pin (a manager): POST {path}/{id}/pin {pin},
 * 4 to 8 digits, hashed as passwords are; POST {path}/{id}/clear-pin. The PIN
 * never leaves the server, nor does its hash; the employee's pinSetAt shows
 * whether they have one.
 */
public class EmployeePinService {

  public static final String PIN = "staff.employee.pin";

  private static final Pattern DIGITS = Pattern.compile("[0-9]{4,8}");

  private final UnitOfWorkFactory uowFactory;
  private final PermissionChecker permissions;
  private final PasswordHasher hasher;
  private final Clock clock;
  private final SetEmployeePinOperation setPin;

  public EmployeePinService(UnitOfWorkFactory uowFactory, PermissionChecker permissions, PasswordHasher hasher,
      Clock clock, SetEmployeePinOperation setPin) {
    this.uowFactory = uowFactory;
    this.permissions = permissions;
    this.hasher = hasher;
    this.clock = clock;
    this.setPin = setPin;
  }

  /** {pin}: 4 to 8 digits, else 422 INVALID_PIN. Replaces any PIN they had. */
  public void setPin(RequestContext rc, long id, JsonNode body) {
    permissions.require(rc, PIN);
    FormFields.requireObject(body);
    var v = Validation.check();
    String pin = null;
    for (Map.Entry<String, JsonNode> e : body.properties()) {
      if (!e.getKey().equals("pin")) {
        v.add(e.getKey(), "UNKNOWN_FIELD", "unknown field '" + e.getKey() + "'");
      } else if (e.getValue().isTextual()) {
        pin = e.getValue().textValue();
      } else if (!e.getValue().isNull()) {
        v.add("pin", "INVALID_PIN", "must be 4 to 8 digits");
      }
    }
    if (v.isValid()) {
      v.required("pin", pin == null || pin.isEmpty() ? null : pin);
    }
    if (v.isValid() && !DIGITS.matcher(pin).matches()) {
      v.add("pin", "INVALID_PIN", "must be 4 to 8 digits");
    }
    v.throwIfInvalid();
    char[] digits = pin.toCharArray();
    String hash;
    try {
      hash = hasher.hash(digits); // before the transaction, like a password
    } finally {
      PasswordHasher.wipe(digits);
    }
    Instant now = clock.instant();
    uowFactory.run(uow -> setPin.execute(uow, new SetEmployeePinOperation.Input(rc.companyId(), id, hash,
        rc.userId(), rc.requestId(), now)));
  }

  /** 409 NO_PIN when they have none. */
  public void clearPin(RequestContext rc, long id) {
    permissions.require(rc, PIN);
    Instant now = clock.instant();
    uowFactory.run(uow -> setPin.execute(uow, new SetEmployeePinOperation.Input(rc.companyId(), id, null,
        rc.userId(), rc.requestId(), now)));
  }
}
