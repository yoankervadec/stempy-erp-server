package com.lesconstructionssapete.stempyerpserver.modules.pos;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import com.fasterxml.jackson.databind.JsonNode;
import com.lesconstructionssapete.stempyerpserver.modules.common.Entities;
import com.lesconstructionssapete.stempyerpserver.modules.devices.Workstation;
import com.lesconstructionssapete.stempyerpserver.modules.gl.JournalEntry;
import com.lesconstructionssapete.stempyerpserver.modules.staff.Employee;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityDefinition;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Field;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Relation;
import com.lesconstructionssapete.stempyerpserver.platform.entity.SortKey;
import com.lesconstructionssapete.stempyerpserver.platform.entity.StandardEntity;

/**
 * A drawer session (docs/ARCHITECTURE.md §33.3): one register's drawer from
 * its opening to its close. Written by the POS (/pos/drawer), read in the
 * back office (/pos/sessions). Read-only: never changed once closed, never
 * deleted. Amounts in the company's base currency.
 */
public final class PosSession extends StandardEntity {

  public static final EntityDefinition<PosSession> DEF = Entities.define("posSession", "pos_sessions",
      PosSession::new);

  public static final Field<PosSession, Long> REGISTER_ID = DEF.integer("registerId", "register_id",
      s -> s.registerId, (s, v) -> s.registerId = v).readOnly();
  /** 1, 2, 3... per register. */
  public static final Field<PosSession, Long> SESSION_NO = DEF.integer("sessionNo", "session_no",
      s -> s.sessionNo, (s, v) -> s.sessionNo = v).readOnly();
  public static final Field<PosSession, SessionStatus> STATUS = DEF.enumeration("status", "status",
      SessionStatus.class, s -> s.status, (s, v) -> s.status = v).readOnly();
  public static final Field<PosSession, Long> WORKSTATION_ID = DEF.integer("workstationId", "workstation_id",
      s -> s.workstationId, (s, v) -> s.workstationId = v).readOnly();
  /** The company's day when it opened. */
  public static final Field<PosSession, LocalDate> BUSINESS_DATE = DEF.date("businessDate", "business_date",
      s -> s.businessDate, (s, v) -> s.businessDate = v).readOnly();
  public static final Field<PosSession, Instant> OPENED_AT = DEF.instant("openedAt", "opened_at",
      s -> s.openedAt, (s, v) -> s.openedAt = v).readOnly();
  public static final Field<PosSession, Long> OPENED_BY_EMPLOYEE_ID = DEF.integer("openedByEmployeeId",
      "opened_by_employee_id", s -> s.openedByEmployeeId, (s, v) -> s.openedByEmployeeId = v).readOnly();
  public static final Field<PosSession, BigDecimal> OPENING_FLOAT = DEF.amount("openingFloat", "opening_float",
      s -> s.openingFloat, (s, v) -> s.openingFloat = v).readOnly();
  /** The opening count by denomination, when it was counted that way. */
  public static final Field<PosSession, JsonNode> OPENING_COUNT = DEF.json("openingCount", "opening_count",
      s -> s.openingCount, (s, v) -> s.openingCount = v).readOnly();
  /** What the opening float took from the safe (positive) or put back (negative). */
  public static final Field<PosSession, BigDecimal> FLOAT_FROM_SAFE = DEF.amount("floatFromSafe",
      "float_from_safe", s -> s.floatFromSafe, (s, v) -> s.floatFromSafe = v).readOnly();
  public static final Field<PosSession, Long> OPENING_JOURNAL_ENTRY_ID = DEF.integer("openingJournalEntryId",
      "opening_journal_entry_id", s -> s.openingJournalEntryId, (s, v) -> s.openingJournalEntryId = v).readOnly();
  public static final Field<PosSession, Instant> CLOSED_AT = DEF.instant("closedAt", "closed_at",
      s -> s.closedAt, (s, v) -> s.closedAt = v).readOnly();
  public static final Field<PosSession, Long> CLOSED_BY_EMPLOYEE_ID = DEF.integer("closedByEmployeeId",
      "closed_by_employee_id", s -> s.closedByEmployeeId, (s, v) -> s.closedByEmployeeId = v).readOnly();
  public static final Field<PosSession, BigDecimal> CASH_EXPECTED = DEF.amount("cashExpected", "cash_expected",
      s -> s.cashExpected, (s, v) -> s.cashExpected = v).readOnly();
  public static final Field<PosSession, BigDecimal> CASH_COUNTED = DEF.amount("cashCounted", "cash_counted",
      s -> s.cashCounted, (s, v) -> s.cashCounted = v).readOnly();
  /** Counted less expected: over (positive) or short (negative). */
  public static final Field<PosSession, BigDecimal> CASH_OVER_SHORT = DEF.amount("cashOverShort",
      "cash_over_short", s -> s.cashOverShort, (s, v) -> s.cashOverShort = v).readOnly();
  /** The cash left in the drawer for the next session. */
  public static final Field<PosSession, BigDecimal> CLOSING_FLOAT = DEF.amount("closingFloat", "closing_float",
      s -> s.closingFloat, (s, v) -> s.closingFloat = v).readOnly();
  public static final Field<PosSession, Long> CLOSING_JOURNAL_ENTRY_ID = DEF.integer("closingJournalEntryId",
      "closing_journal_entry_id", s -> s.closingJournalEntryId, (s, v) -> s.closingJournalEntryId = v).readOnly();
  /** 1 while the register's OPEN session, NULL once CLOSED (the unique key); kept by PosSessionRepository. */
  public static final Field<PosSession, Long> OPEN_KEY = DEF.integer("openKey", "open_key",
      s -> s.openKey, (s, v) -> s.openKey = v).internal();

  public static final Relation<PosSession, PosRegister> REGISTER_REL = DEF.manyToOne("register",
      () -> PosRegister.DEF, "register_id");
  public static final Relation<PosSession, Workstation> WORKSTATION_REL = DEF.manyToOne("workstation",
      () -> Workstation.DEF, "workstation_id");
  public static final Relation<PosSession, Employee> OPENED_BY_REL = DEF.manyToOne("openedByEmployee",
      () -> Employee.DEF, "opened_by_employee_id");
  public static final Relation<PosSession, Employee> CLOSED_BY_REL = DEF.manyToOne("closedByEmployee",
      () -> Employee.DEF, "closed_by_employee_id");

  /** UI hints (docs/ARCHITECTURE.md §23.4): newest first. */
  static {
    OPENING_JOURNAL_ENTRY_ID.references(() -> JournalEntry.DEF);
    CLOSING_JOURNAL_ENTRY_ID.references(() -> JournalEntry.DEF);
    for (Field<PosSession, BigDecimal> f : List.of(OPENING_FLOAT, FLOAT_FROM_SAFE, CASH_EXPECTED, CASH_COUNTED,
        CASH_OVER_SHORT, CLOSING_FLOAT)) {
      f.money().rounded();
    }
    DEF.listColumns(REGISTER_ID, SESSION_NO, STATUS, BUSINESS_DATE, OPENED_BY_EMPLOYEE_ID, CLOSED_AT,
        CASH_OVER_SHORT).defaultSort(SortKey.desc(OPENED_AT));
  }

  private Long registerId;
  private Long sessionNo;
  private SessionStatus status;
  private Long workstationId;
  private LocalDate businessDate;
  private Instant openedAt;
  private Long openedByEmployeeId;
  private BigDecimal openingFloat;
  private JsonNode openingCount;
  private BigDecimal floatFromSafe;
  private Long openingJournalEntryId;
  private Instant closedAt;
  private Long closedByEmployeeId;
  private BigDecimal cashExpected;
  private BigDecimal cashCounted;
  private BigDecimal cashOverShort;
  private BigDecimal closingFloat;
  private Long closingJournalEntryId;
  private Long openKey;
}
