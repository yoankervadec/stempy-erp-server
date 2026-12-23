package com.lesconstructionssapete.stempyerpserver.modules.pos;

import java.util.Iterator;
import java.util.List;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.lesconstructionssapete.stempyerpserver.modules.pos.TillService.Till;
import com.lesconstructionssapete.stempyerpserver.modules.staff.StaffApi;
import com.lesconstructionssapete.stempyerpserver.modules.staff.StaffApi.PosEmployee;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.error.Validation;
import com.lesconstructionssapete.stempyerpserver.platform.error.ValidationFailedException;
import com.lesconstructionssapete.stempyerpserver.platform.security.LoginThrottle;
import com.lesconstructionssapete.stempyerpserver.platform.security.PasswordHasher;
import com.lesconstructionssapete.stempyerpserver.platform.security.PermissionChecker;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;

/**
 * Approvals at the till (docs/ARCHITECTURE.md §32.7, §33.12, §33.15 step
 * 4f): another employee's staff ID and PIN, sent with the request that was
 * refused, as {@code "approval": {"employeeNo", "pin"}} in its body. It
 * stands in for a permission the cashier's POS role doesn't give (a void, a
 * copy of a receipt, a paid out, a no sale), or covers what is above the
 * cashier's limits (CartLimits). Nothing is stored between the refusal and
 * the approval: the till sends the same request again, with it.
 *
 * <p>
 * The approver is checked by StaffApi.checkPin at the till's store, in the
 * request's transaction: an employee who may work there, whose enabled POS
 * role gives the permission. Every check counts on the till's throttle (as
 * a sign-in does: PosModule.TILL_MAX_FAILURES) and on the staff ID's; a
 * success gives back only its own attempt. A failure is 422 approval:
 * INVALID_APPROVAL, whatever failed.
 */
public class TillApprovals {

  /** The body's key. */
  static final String FIELD = "approval";

  private final StaffApi staff;
  private final LoginThrottle tillThrottle;
  private final PermissionChecker permissions;

  public TillApprovals(StaffApi staff, LoginThrottle tillThrottle, PermissionChecker permissions) {
    this.staff = staff;
    this.tillThrottle = tillThrottle;
    this.permissions = permissions;
  }

  /** An approval as sent; {@code pin} is wiped once checked. */
  record Approval(String employeeNo, char[] pin) {

    void wipe() {
      PasswordHasher.wipe(pin);
    }

    @Override
    public String toString() {
      return "Approval[employeeNo=" + employeeNo + "]";
    }
  }

  /**
   * The body's approval, checked for its shape (422 approval.employeeNo,
   * approval.pin: REQUIRED, INVALID_TYPE, TOO_LONG; approval: INVALID_TYPE;
   * an unknown field), or null when the body has none. Problems go to
   * {@code v}.
   */
  static Approval read(Validation v, JsonNode body) {
    JsonNode a = body == null ? null : body.get(FIELD);
    if (a == null || a.isNull()) {
      return null;
    }
    if (!a.isObject()) {
      v.add(FIELD, "INVALID_TYPE", "must be an object {employeeNo, pin}");
      return null;
    }
    for (Iterator<String> it = a.fieldNames(); it.hasNext();) {
      String f = it.next();
      if (!f.equals("employeeNo") && !f.equals("pin")) {
        v.add(FIELD + "." + f, "UNKNOWN_FIELD", "unknown field '" + f + "'");
      }
    }
    String employeeNo = text(v, FIELD + ".employeeNo", a.get("employeeNo"), PosService.MAX_EMPLOYEE_NO_LENGTH);
    String pin = text(v, FIELD + ".pin", a.get("pin"), PosService.MAX_PIN_LENGTH);
    return employeeNo == null || pin == null ? null : new Approval(employeeNo, pin.toCharArray());
  }

  /** The body without its approval: what an Idempotency-Key's hash is taken of, so no PIN goes into it. */
  static JsonNode withoutApproval(JsonNode body) {
    if (body == null || !body.isObject() || !body.has(FIELD)) {
      return body;
    }
    ObjectNode copy = ((ObjectNode) body).deepCopy();
    copy.remove(FIELD);
    return copy;
  }

  /**
   * The approver of {@code permission} at the till: 422 approval:
   * INVALID_APPROVAL unless their staff ID and PIN match an employee who may
   * work at the till's store and whose POS role gives it; 429
   * LOGIN_RATE_LIMITED past either throttle. The PIN is wiped.
   */
  PosEmployee approver(UnitOfWork uow, Till till, long companyId, Approval approval, String permission) {
    String tillKey = "till|" + companyId + "|" + till.workstation().id();
    try {
      tillThrottle.reserve(tillKey); // counted before the check, as at the sign-in
      PosEmployee approver = staff.checkPin(uow, companyId, approval.employeeNo(), approval.pin(),
          till.register().storeSiteId(), permission).orElseThrow(TillApprovals::invalid);
      tillThrottle.release(tillKey);
      return approver;
    } finally {
      approval.wipe();
    }
  }

  /**
   * Who approved {@code permission}: null when the cashier holds it (an
   * approval sent anyway is ignored, unchecked); else the approver, or 403
   * PERMISSION_DENIED without an approval, as before.
   */
  Long requireOrApprove(UnitOfWork uow, RequestContext rc, Till till, String permission, Approval approval) {
    if (rc.hasPermission(permission)) {
      if (approval != null) {
        approval.wipe();
      }
      return null;
    }
    if (approval == null) {
      permissions.require(rc, permission); // 403 PERMISSION_DENIED, unless the checker allows it another way
      return null;
    }
    return approver(uow, till, rc.companyId(), approval, permission).id();
  }

  /**
   * Who approved those of {@code permissions} the cashier lacks, one
   * approver for them all: null when the cashier holds them all (an approval
   * sent anyway is ignored, unchecked); 403 PERMISSION_DENIED without an
   * approval; 422 INVALID_APPROVAL when the approver lacks one.
   */
  Long requireOrApproveAll(UnitOfWork uow, RequestContext rc, Till till, List<String> permissions,
      Approval approval) {
    List<String> missing = permissions.stream().filter(p -> !rc.hasPermission(p)).distinct().toList();
    if (missing.isEmpty()) {
      if (approval != null) {
        approval.wipe();
      }
      return null;
    }
    if (approval == null) {
      missing.forEach(p -> this.permissions.require(rc, p));
      return null;
    }
    PosEmployee approver = approver(uow, till, rc.companyId(), approval, missing.get(0));
    if (!approver.permissions().containsAll(missing)) {
      throw invalid();
    }
    return approver.id();
  }

  /** 422 approval: INVALID_APPROVAL. */
  static ValidationFailedException invalid() {
    Validation v = Validation.check();
    v.add(FIELD, "INVALID_APPROVAL", "the approver's staff ID or PIN is wrong, or they may not approve this");
    return new ValidationFailedException("The approval was refused", v.errors());
  }

  private static String text(Validation v, String field, JsonNode n, int max) {
    if (n == null || n.isNull()) {
      v.add(field, "REQUIRED", "is required");
      return null;
    }
    if (!n.isTextual()) {
      v.add(field, "INVALID_TYPE", "must be a string");
      return null;
    }
    String s = n.textValue().strip();
    if (s.isEmpty()) {
      v.add(field, "REQUIRED", "is required");
      return null;
    }
    int before = v.errors().size();
    v.maxLength(field, s, max);
    return v.errors().size() > before ? null : s;
  }
}
