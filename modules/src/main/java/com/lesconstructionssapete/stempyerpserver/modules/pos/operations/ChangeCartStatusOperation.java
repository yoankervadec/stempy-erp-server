package com.lesconstructionssapete.stempyerpserver.modules.pos.operations;

import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosCartRepository;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosCartRepository.StoredCart;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosCart;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosTransaction;
import com.lesconstructionssapete.stempyerpserver.modules.pos.TransactionStatus;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditEntry;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditLog;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.write.EntityChanged.FieldChange;
import com.lesconstructionssapete.stempyerpserver.platform.write.WriteContext;

/**
 * A cart's status change (docs/ARCHITECTURE.md §33.4), on a cart the caller
 * locked and checked: marked open once created, suspended, saved as a quote
 * (§33.15 step 9c), resumed on a register (a quote moving to its store), or
 * voided (moved to the finished transactions). Audited on the cart
 * (SUSPENDED, QUOTED, RESUMED), a void on the transaction it becomes
 * (VOIDED), with what changed, so its history shows it.
 */
public class ChangeCartStatusOperation implements Operation<ChangeCartStatusOperation.Input, Void> {

  public enum Change {
    MARK_OPEN, SUSPEND, QUOTE, RESUME, VOID
  }

  /**
   * @param cart       the cart as locked
   * @param registerId RESUME: the register it moves to
   * @param sessionId  RESUME: that register's open session
   * @param employeeId SUSPEND, QUOTE, VOID: who did it
   * @param reasonCode VOID: the reason code, null for a cart without lines
   * @param note       SUSPEND, QUOTE: the cart's note (null keeps none); VOID: the void's note
   * @param approvedBy VOID: who approved it when the cashier may not void; null otherwise
   * @param storeId    RESUME: the register's store (a quote moves to it)
   * @param quoteNo    QUOTE: its number, the one it has or a new one
   * @param quotedOn   QUOTE: the session's business date
   */
  public record Input(long companyId, StoredCart cart, Change change, Long registerId, Long sessionId,
      Long employeeId, String reasonCode, String note, Long approvedBy, Instant at, long userId,
      String requestId, Long storeId, String quoteNo, LocalDate quotedOn) {

    public Input(long companyId, StoredCart cart, Change change, Long registerId, Long sessionId,
        Long employeeId, String reasonCode, String note, Long approvedBy, Instant at, long userId,
        String requestId) {
      this(companyId, cart, change, registerId, sessionId, employeeId, reasonCode, note, approvedBy, at, userId,
          requestId, null, null, null);
    }
  }

  private final PosCartRepository carts;
  private final AuditLog audit;

  public ChangeCartStatusOperation(PosCartRepository carts, AuditLog audit) {
    this.carts = carts;
    this.audit = audit;
  }

  @Override
  public Void execute(UnitOfWork uow, Input in) {
    StoredCart c = in.cart();
    Map<String, FieldChange> changes = new LinkedHashMap<>();
    String action;
    switch (in.change()) {
      case MARK_OPEN -> {
        carts.markOpen(uow, in.companyId(), c.id());
        return null; // part of the creation, audited as CREATED
      }
      case SUSPEND -> {
        carts.suspend(uow, ctx(in), c.id(), in.employeeId(), in.note());
        action = "SUSPENDED";
        status(changes, c.status(), TransactionStatus.SUSPENDED);
        changes.put(PosCart.SUSPENDED_BY_EMPLOYEE_ID.name(), new FieldChange(
            str(c.suspendedByEmployeeId()), str(in.employeeId())));
        if (!java.util.Objects.equals(c.note(), in.note())) {
          changes.put(PosCart.NOTE.name(), new FieldChange(c.note(), in.note()));
        }
      }
      case QUOTE -> {
        carts.saveQuote(uow, ctx(in), c.id(), in.employeeId(), in.quoteNo(), in.quotedOn(), in.note());
        action = "QUOTED";
        status(changes, c.status(), TransactionStatus.QUOTE);
        if (!in.quoteNo().equals(c.quoteNo())) {
          changes.put(PosCart.QUOTE_NO.name(), new FieldChange(c.quoteNo(), in.quoteNo()));
        }
        changes.put(PosCart.QUOTED_BY_EMPLOYEE_ID.name(), new FieldChange(null, str(in.employeeId())));
        changes.put(PosCart.QUOTED_ON.name(), new FieldChange(null, in.quotedOn().toString()));
        if (!java.util.Objects.equals(c.note(), in.note())) {
          changes.put(PosCart.NOTE.name(), new FieldChange(c.note(), in.note()));
        }
      }
      case RESUME -> {
        long storeId = in.storeId() == null ? c.storeId() : in.storeId();
        boolean moved = storeId != c.storeId();
        carts.resume(uow, ctx(in), c.id(), in.registerId(), in.sessionId(), storeId, moved);
        action = "RESUMED";
        status(changes, c.status(), TransactionStatus.OPEN);
        if (moved) {
          changes.put(PosCart.STORE_ID.name(), new FieldChange(str(c.storeId()), str(storeId)));
        }
        if (c.registerId() != in.registerId()) {
          changes.put(PosCart.REGISTER_ID.name(), new FieldChange(str(c.registerId()), str(in.registerId())));
        }
        changes.put(PosCart.SESSION_ID.name(), new FieldChange(str(c.sessionId()), str(in.sessionId())));
      }
      case VOID -> {
        carts.voidCart(uow, ctx(in), c.id(), in.employeeId(), in.reasonCode(), in.note(), in.approvedBy());
        action = "VOIDED";
        status(changes, c.status(), TransactionStatus.VOIDED);
        changes.put(PosTransaction.VOIDED_BY_EMPLOYEE_ID.name(), new FieldChange(null, str(in.employeeId())));
        if (in.reasonCode() != null) {
          changes.put(PosTransaction.VOID_REASON_CODE.name(), new FieldChange(null, in.reasonCode()));
        }
        if (in.note() != null) {
          changes.put(PosTransaction.VOID_NOTE.name(), new FieldChange(null, in.note()));
        }
        if (in.approvedBy() != null) {
          changes.put(PosTransaction.VOID_APPROVED_BY_EMPLOYEE_ID.name(), new FieldChange(null,
              str(in.approvedBy())));
        }
      }
      default -> throw new IllegalStateException(in.change().name());
    }
    audit.record(uow, new AuditEntry(in.change() == Change.VOID ? PosTransaction.DEF.name() : PosCart.DEF.name(),
        c.id(), in.companyId(), action, in.userId(),
        in.requestId(), in.at(), changes));
    return null;
  }

  private static void status(Map<String, FieldChange> changes, TransactionStatus from, TransactionStatus to) {
    changes.put(PosCart.STATUS.name(), new FieldChange(from.name(), to.name()));
  }

  private static String str(Long value) {
    return value == null ? null : value.toString();
  }

  private static WriteContext ctx(Input in) {
    return new WriteContext(in.companyId(), in.userId(), in.at());
  }
}
