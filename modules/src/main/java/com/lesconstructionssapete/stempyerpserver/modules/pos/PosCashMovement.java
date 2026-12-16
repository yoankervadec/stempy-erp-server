package com.lesconstructionssapete.stempyerpserver.modules.pos;

import java.math.BigDecimal;

import com.lesconstructionssapete.stempyerpserver.modules.common.Entities;
import com.lesconstructionssapete.stempyerpserver.modules.gl.Account;
import com.lesconstructionssapete.stempyerpserver.modules.gl.JournalEntry;
import com.lesconstructionssapete.stempyerpserver.modules.staff.Employee;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityDefinition;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Field;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Relation;
import com.lesconstructionssapete.stempyerpserver.platform.entity.SortKey;
import com.lesconstructionssapete.stempyerpserver.platform.entity.StandardEntity;

/**
 * Cash in or out of a session's drawer, or the drawer opened without a sale
 * (docs/ARCHITECTURE.md §33.3). Written by the POS (/pos/drawer/...), read in
 * the back office (/pos/cash-movements). Read-only: a mistake is corrected by
 * another movement.
 */
public final class PosCashMovement extends StandardEntity {

  public static final EntityDefinition<PosCashMovement> DEF = Entities.define("posCashMovement",
      "pos_cash_movements", PosCashMovement::new);

  public static final Field<PosCashMovement, Long> SESSION_ID = DEF.integer("sessionId", "session_id",
      m -> m.sessionId, (m, v) -> m.sessionId = v).readOnly();
  /** 1, 2, 3... per session. */
  public static final Field<PosCashMovement, Long> MOVEMENT_NO = DEF.integer("movementNo", "movement_no",
      m -> m.movementNo, (m, v) -> m.movementNo = v).readOnly();
  public static final Field<PosCashMovement, CashMovementKind> KIND = DEF.enumeration("kind", "kind",
      CashMovementKind.class, m -> m.kind, (m, v) -> m.kind = v).readOnly();
  /** Positive; 0 for NO_SALE. */
  public static final Field<PosCashMovement, BigDecimal> AMOUNT = DEF.amount("amount", "amount",
      m -> m.amount, (m, v) -> m.amount = v).readOnly();
  /** PAID_OUT: the expense; PAID_IN: where the cash comes from. */
  public static final Field<PosCashMovement, Long> GL_ACCOUNT_ID = DEF.integer("glAccountId", "gl_account_id",
      m -> m.glAccountId, (m, v) -> m.glAccountId = v).readOnly();
  public static final Field<PosCashMovement, String> REASON_CODE = DEF.string("reasonCode", "reason_code",
      m -> m.reasonCode, (m, v) -> m.reasonCode = v).readOnly().maxLength(20);
  public static final Field<PosCashMovement, String> NOTE = DEF.string("note", "note", m -> m.note,
      (m, v) -> m.note = v).readOnly().maxLength(255);
  public static final Field<PosCashMovement, Long> EMPLOYEE_ID = DEF.integer("employeeId", "employee_id",
      m -> m.employeeId, (m, v) -> m.employeeId = v).readOnly();
  /** Who approved a paid out or no sale the cashier's POS role doesn't allow (§33.15 step 4f). */
  public static final Field<PosCashMovement, Long> APPROVED_BY_EMPLOYEE_ID = DEF.integer("approvedByEmployeeId",
      "approved_by_employee_id", m -> m.approvedByEmployeeId, (m, v) -> m.approvedByEmployeeId = v).readOnly();
  public static final Field<PosCashMovement, Long> JOURNAL_ENTRY_ID = DEF.integer("journalEntryId",
      "journal_entry_id", m -> m.journalEntryId, (m, v) -> m.journalEntryId = v).readOnly();

  public static final Relation<PosCashMovement, PosSession> SESSION_REL = DEF.manyToOne("session",
      () -> PosSession.DEF, "session_id");
  public static final Relation<PosCashMovement, Account> GL_ACCOUNT_REL = DEF.manyToOne("glAccount",
      () -> Account.DEF, "gl_account_id");
  public static final Relation<PosCashMovement, Employee> EMPLOYEE_REL = DEF.manyToOne("employee",
      () -> Employee.DEF, "employee_id");
  public static final Relation<PosCashMovement, Employee> APPROVED_BY_REL = DEF.manyToOne("approvedByEmployee",
      () -> Employee.DEF, "approved_by_employee_id");

  /** UI hints (docs/ARCHITECTURE.md §23.4): newest first. */
  static {
    JOURNAL_ENTRY_ID.references(() -> JournalEntry.DEF);
    AMOUNT.money().rounded();
    DEF.listColumns(SESSION_ID, MOVEMENT_NO, KIND, AMOUNT, REASON_CODE, EMPLOYEE_ID, NOTE)
        .defaultSort(SortKey.desc(SESSION_ID), SortKey.desc(MOVEMENT_NO));
  }

  private Long sessionId;
  private Long movementNo;
  private CashMovementKind kind;
  private BigDecimal amount;
  private Long glAccountId;
  private String reasonCode;
  private String note;
  private Long employeeId;
  private Long approvedByEmployeeId;
  private Long journalEntryId;
}
