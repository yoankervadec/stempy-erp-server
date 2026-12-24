package com.lesconstructionssapete.stempyerpserver.modules.pos;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.platform.db.Jdbc;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.query.Select;
import com.lesconstructionssapete.stempyerpserver.platform.query.Update;
import com.lesconstructionssapete.stempyerpserver.platform.write.WriteContext;

/**
 * Drawer sessions, their cash movements and counts (pos_sessions,
 * pos_cash_movements, pos_session_counts; docs/ARCHITECTURE.md §33.3), and
 * what they read of registers, stores, tender types and the POS setup.
 */
public class PosSessionRepository {

  /** A live register and its live store. */
  public record TillRegister(long id, String code, String name, boolean isEnabled, boolean hasCashDrawer,
      Long cashAccountId, long storeId, String storeCode, String storeName, long storeSiteId,
      boolean storeIsEnabled, long walkInCustomerId, Long storeDimensionValueId, BigDecimal chequeLimit,
      BigDecimal minimumDepositPercent) {
  }

  public record StoredSession(long id, long version, long registerId, int sessionNo, SessionStatus status,
      long workstationId, LocalDate businessDate, Instant openedAt, long openedByEmployeeId,
      BigDecimal openingFloat, BigDecimal floatFromSafe, Long openingJournalEntryId, Instant closedAt,
      Long closedByEmployeeId, BigDecimal cashExpected, BigDecimal cashCounted, BigDecimal cashOverShort,
      BigDecimal closingFloat, Long closingJournalEntryId) {
  }

  /** @param approvedByEmployeeId who approved it when the cashier's role doesn't allow it; null otherwise */
  public record StoredMovement(long id, long sessionId, int movementNo, CashMovementKind kind, BigDecimal amount, Long glAccountId,
      String reasonCode, String note, long employeeId, Long approvedByEmployeeId, Long journalEntryId,
      Instant createdAt) {
  }

  public record StoredCount(long tenderTypeId, BigDecimal expected, BigDecimal counted, BigDecimal overShort) {
  }

  /** An enabled live tender type counted at the close. glAccountId null: cash (the register's till). */
  public record CountedTender(long id, String code, String name, TenderKind kind, Long glAccountId) {
  }

  /** The POS setup's accounts a session posts to; both null without a setup. */
  public record SessionAccounts(Long safeAccountId, Long overShortAccountId, Long roundingAccountId,
      Long depositsAccountId) {
  }

  // ---- registers ----

  /** The live register on this workstation, with its store; lock: FOR UPDATE (both rows). */
  public Optional<TillRegister> registerOfWorkstation(UnitOfWork uow, long companyId, long workstationId,
      boolean lock) {
    return Jdbc.queryFirst(uow, """
        SELECT r.id, r.code, r.name, r.is_enabled, r.has_cash_drawer, r.cash_account_id, r.store_id,
               s.code AS store_code, s.name AS store_name, s.site_id, s.is_enabled AS store_is_enabled,
               s.walk_in_customer_id, s.gl_dimension_value_id, s.cheque_limit, s.minimum_deposit_percent
        FROM pos_registers r JOIN pos_stores s ON s.company_id = r.company_id AND s.id = r.store_id
        WHERE r.company_id = ? AND r.workstation_id = ? AND r.deleted_at IS NULL AND s.deleted_at IS NULL"""
        + (lock ? " FOR UPDATE" : ""),
        PosSessionRepository::register, companyId, workstationId);
  }

  /** A live register of the company by id, with its store. */
  public Optional<TillRegister> register(UnitOfWork uow, long companyId, long registerId) {
    return Jdbc.queryFirst(uow, """
        SELECT r.id, r.code, r.name, r.is_enabled, r.has_cash_drawer, r.cash_account_id, r.store_id,
               s.code AS store_code, s.name AS store_name, s.site_id, s.is_enabled AS store_is_enabled,
               s.walk_in_customer_id, s.gl_dimension_value_id, s.cheque_limit, s.minimum_deposit_percent
        FROM pos_registers r JOIN pos_stores s ON s.company_id = r.company_id AND s.id = r.store_id
        WHERE r.company_id = ? AND r.id = ?""",
        PosSessionRepository::register, companyId, registerId);
  }

  /** Whether the register ever had a session: then it can't be deleted. */
  public boolean hasSessions(UnitOfWork uow, long companyId, long registerId) {
    return Select.from(PosSession.DEF).where(PosSession.REGISTER_ID.eq(registerId)).includeDeleted()
        .exists(uow, companyId);
  }

  // ---- sessions ----

  /** The register's OPEN session; lock: FOR UPDATE. */
  public Optional<StoredSession> openSession(UnitOfWork uow, long companyId, long registerId, boolean lock) {
    Select<PosSession> q = Select.from(PosSession.DEF).includeDeleted()
        .where(PosSession.REGISTER_ID.eq(registerId)).where(PosSession.STATUS.eq(SessionStatus.OPEN));
    return (lock ? q.forUpdate() : q).first(uow, companyId).map(PosSessionRepository::session);
  }

  public Optional<StoredSession> session(UnitOfWork uow, long companyId, long id) {
    return Select.from(PosSession.DEF).includeDeleted().where(PosSession.DEF.id().eq(id)).first(uow, companyId)
        .map(PosSessionRepository::session);
  }

  /** The register's last CLOSED session. */
  public Optional<StoredSession> lastClosed(UnitOfWork uow, long companyId, long registerId) {
    return Select.from(PosSession.DEF).includeDeleted()
        .where(PosSession.REGISTER_ID.eq(registerId)).where(PosSession.STATUS.eq(SessionStatus.CLOSED))
        .orderByDesc(PosSession.SESSION_NO).first(uow, companyId).map(PosSessionRepository::session);
  }

  /** The next session number of the register (the register row is locked by the caller). */
  public int nextSessionNo(UnitOfWork uow, long companyId, long registerId) {
    return Jdbc.queryFirst(uow, "SELECT COALESCE(MAX(session_no), 0) + 1 FROM pos_sessions"
        + " WHERE company_id = ? AND register_id = ?", rs -> rs.getInt(1), companyId, registerId).orElse(1);
  }

  public long insertSession(UnitOfWork uow, long companyId, long registerId, int sessionNo, long workstationId,
      LocalDate businessDate, Instant openedAt, long employeeId, BigDecimal openingFloat, String openingCount,
      BigDecimal floatFromSafe, long userId) {
    return Jdbc.insert(uow, """
        INSERT INTO pos_sessions (company_id, version, register_id, session_no, status, open_key, workstation_id,
          business_date, opened_at, opened_by_employee_id, opening_float, opening_count, float_from_safe,
          created_at, created_by, updated_at, updated_by, live_key)
        VALUES (?, 0, ?, ?, 'OPEN', 1, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 1)""",
        companyId, registerId, sessionNo, workstationId, businessDate, openedAt, employeeId, openingFloat,
        openingCount, floatFromSafe, openedAt, userId, openedAt, userId);
  }

  public void setOpeningEntry(UnitOfWork uow, long companyId, long sessionId, long journalEntryId) {
    Jdbc.update(uow, "UPDATE pos_sessions SET opening_journal_entry_id = ? WHERE company_id = ? AND id = ?",
        journalEntryId, companyId, sessionId);
  }

  /** CLOSED, with what was counted; open_key cleared so the register may open the next one. */
  public void close(UnitOfWork uow, long companyId, long sessionId, Instant closedAt, long employeeId,
      BigDecimal cashExpected, BigDecimal cashCounted, BigDecimal cashOverShort, BigDecimal closingFloat,
      Long journalEntryId, long userId) {
    Update.of(PosSession.DEF)
        .set(PosSession.STATUS, SessionStatus.CLOSED)
        .set(PosSession.OPEN_KEY, null)
        .set(PosSession.CLOSED_AT, closedAt)
        .set(PosSession.CLOSED_BY_EMPLOYEE_ID, employeeId)
        .set(PosSession.CASH_EXPECTED, cashExpected)
        .set(PosSession.CASH_COUNTED, cashCounted)
        .set(PosSession.CASH_OVER_SHORT, cashOverShort)
        .set(PosSession.CLOSING_FLOAT, closingFloat)
        .set(PosSession.CLOSING_JOURNAL_ENTRY_ID, journalEntryId)
        .where(PosSession.DEF.id().eq(sessionId))
        .where(PosSession.STATUS.eq(SessionStatus.OPEN))
        .run(uow, new WriteContext(companyId, userId, closedAt));
  }

  // ---- cash movements ----

  public long insertMovement(UnitOfWork uow, long companyId, long sessionId, CashMovementKind kind,
      BigDecimal amount, Long glAccountId, String reasonCode, String note, long employeeId, Long approvedBy,
      Instant at, long userId) {
    int no = Jdbc.queryFirst(uow, "SELECT COALESCE(MAX(movement_no), 0) + 1 FROM pos_cash_movements"
        + " WHERE company_id = ? AND session_id = ?", rs -> rs.getInt(1), companyId, sessionId).orElse(1);
    return Jdbc.insert(uow, """
        INSERT INTO pos_cash_movements (company_id, version, session_id, movement_no, kind, amount, gl_account_id,
          reason_code, note, employee_id, approved_by_employee_id, created_at, created_by, updated_at, updated_by,
          live_key)
        VALUES (?, 0, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 1)""",
        companyId, sessionId, no, kind, amount, glAccountId, reasonCode, note, employeeId, approvedBy, at, userId, at,
        userId);
  }

  public void setMovementEntry(UnitOfWork uow, long companyId, long movementId, long journalEntryId) {
    Jdbc.update(uow, "UPDATE pos_cash_movements SET journal_entry_id = ? WHERE company_id = ? AND id = ?",
        journalEntryId, companyId, movementId);
  }

  /** The session's movements, in order. */
  public List<StoredMovement> movements(UnitOfWork uow, long companyId, long sessionId) {
    return Select.from(PosCashMovement.DEF).includeDeleted().where(PosCashMovement.SESSION_ID.eq(sessionId))
        .orderBy(PosCashMovement.MOVEMENT_NO).list(uow, companyId).stream()
        .map(PosSessionRepository::movement).toList();
  }

  public Optional<StoredMovement> movement(UnitOfWork uow, long companyId, long id) {
    return Select.from(PosCashMovement.DEF).includeDeleted().where(PosCashMovement.DEF.id().eq(id))
        .first(uow, companyId).map(PosSessionRepository::movement);
  }

  // ---- counts ----

  public void insertCount(UnitOfWork uow, long companyId, long sessionId, long tenderTypeId, BigDecimal expected,
      BigDecimal counted, BigDecimal overShort, String detail, Instant at, long userId) {
    Jdbc.insert(uow, """
        INSERT INTO pos_session_counts (company_id, version, session_id, tender_type_id, expected_amount,
          counted_amount, over_short_amount, count_detail, created_at, created_by, updated_at, updated_by, live_key)
        VALUES (?, 0, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 1)""",
        companyId, sessionId, tenderTypeId, expected, counted, overShort, detail, at, userId, at, userId);
  }

  public List<StoredCount> counts(UnitOfWork uow, long companyId, long sessionId) {
    return Jdbc.queryList(uow, """
        SELECT tender_type_id, expected_amount, counted_amount, over_short_amount
        FROM pos_session_counts WHERE company_id = ? AND session_id = ? ORDER BY id""",
        rs -> new StoredCount(rs.getLong(1), rs.getBigDecimal(2), rs.getBigDecimal(3), rs.getBigDecimal(4)),
        companyId, sessionId);
  }

  // ---- tender types and setup ----

  /** The company's enabled live tender types counted at the close, in their order. */
  public List<CountedTender> countedTenders(UnitOfWork uow, long companyId) {
    return Select.from(TenderType.DEF)
        .where(TenderType.IS_COUNTED.eq(true)).where(TenderType.IS_ENABLED.eq(true))
        .orderBy(TenderType.SORT_ORDER).orderBy(TenderType.CODE)
        .list(uow, companyId).stream().map(PosSessionRepository::tender).toList();
  }

  /** An enabled tender type as the till's payment buttons need it (§33.15 step 9g). */
  public record TillTender(long id, String code, String name, TenderKind kind, boolean isCounted,
      boolean givesChange, boolean mayRefund, long sortOrder) {
  }

  /** The company's enabled live tender types, in their buttons' order. */
  public List<TillTender> tillTenders(UnitOfWork uow, long companyId) {
    return Select.from(TenderType.DEF).where(TenderType.IS_ENABLED.eq(true))
        .orderBy(TenderType.SORT_ORDER).orderBy(TenderType.CODE).list(uow, companyId).stream()
        .map(t -> new TillTender(t.id(), TenderType.CODE.get(t), TenderType.NAME.get(t), TenderType.KIND.get(t),
            Boolean.TRUE.equals(TenderType.IS_COUNTED.get(t)), Boolean.TRUE.equals(TenderType.GIVES_CHANGE.get(t)),
            Boolean.TRUE.equals(TenderType.MAY_REFUND.get(t)),
            TenderType.SORT_ORDER.get(t) == null ? 0 : TenderType.SORT_ORDER.get(t)))
        .toList();
  }

  /** Tender types by id, enabled or not, deleted included: what a closed session's counts name. */
  public List<CountedTender> tenders(UnitOfWork uow, long companyId, List<Long> ids) {
    if (ids.isEmpty()) {
      return List.of();
    }
    return Select.from(TenderType.DEF).includeDeleted().where(TenderType.DEF.id().in(ids))
        .orderBy(TenderType.SORT_ORDER).orderBy(TenderType.CODE)
        .list(uow, companyId).stream().map(PosSessionRepository::tender).toList();
  }

  /** The POS setup's options for the till (§33.15 step 9f1); the defaults without a setup. */
  public record PosOptions(boolean orderChangesAnyStore) {
  }

  public PosOptions options(UnitOfWork uow, long companyId) {
    return Select.from(PosSetup.DEF).first(uow, companyId)
        .map(s -> new PosOptions(!Boolean.FALSE.equals(PosSetup.ORDER_CHANGES_ANY_STORE.get(s))))
        .orElse(new PosOptions(true));
  }

  public SessionAccounts accounts(UnitOfWork uow, long companyId) {
    return Select.from(PosSetup.DEF).first(uow, companyId)
        .map(s -> new SessionAccounts(PosSetup.SAFE_ACCOUNT_ID.get(s), PosSetup.OVER_SHORT_ACCOUNT_ID.get(s),
            PosSetup.ROUNDING_ACCOUNT_ID.get(s), PosSetup.DEPOSITS_ACCOUNT_ID.get(s)))
        .orElse(new SessionAccounts(null, null, null, null));
  }

  // ---- mapping ----

  private static TillRegister register(ResultSet rs) throws SQLException {
    return new TillRegister(rs.getLong("id"), rs.getString("code"), rs.getString("name"),
        rs.getBoolean("is_enabled"), rs.getBoolean("has_cash_drawer"), rs.getObject("cash_account_id", Long.class),
        rs.getLong("store_id"), rs.getString("store_code"), rs.getString("store_name"), rs.getLong("site_id"),
        rs.getBoolean("store_is_enabled"), rs.getLong("walk_in_customer_id"),
        rs.getObject("gl_dimension_value_id", Long.class), rs.getBigDecimal("cheque_limit"),
        rs.getBigDecimal("minimum_deposit_percent"));
  }

  private static StoredSession session(PosSession s) {
    return new StoredSession(s.id(), s.version(), PosSession.REGISTER_ID.get(s),
        PosSession.SESSION_NO.get(s).intValue(), PosSession.STATUS.get(s), PosSession.WORKSTATION_ID.get(s),
        PosSession.BUSINESS_DATE.get(s), PosSession.OPENED_AT.get(s), PosSession.OPENED_BY_EMPLOYEE_ID.get(s),
        PosSession.OPENING_FLOAT.get(s), PosSession.FLOAT_FROM_SAFE.get(s),
        PosSession.OPENING_JOURNAL_ENTRY_ID.get(s), PosSession.CLOSED_AT.get(s),
        PosSession.CLOSED_BY_EMPLOYEE_ID.get(s), PosSession.CASH_EXPECTED.get(s), PosSession.CASH_COUNTED.get(s),
        PosSession.CASH_OVER_SHORT.get(s), PosSession.CLOSING_FLOAT.get(s),
        PosSession.CLOSING_JOURNAL_ENTRY_ID.get(s));
  }

  private static StoredMovement movement(PosCashMovement m) {
    return new StoredMovement(m.id(), PosCashMovement.SESSION_ID.get(m), PosCashMovement.MOVEMENT_NO.get(m).intValue(),
        PosCashMovement.KIND.get(m), PosCashMovement.AMOUNT.get(m), PosCashMovement.GL_ACCOUNT_ID.get(m),
        PosCashMovement.REASON_CODE.get(m), PosCashMovement.NOTE.get(m), PosCashMovement.EMPLOYEE_ID.get(m),
        PosCashMovement.APPROVED_BY_EMPLOYEE_ID.get(m), PosCashMovement.JOURNAL_ENTRY_ID.get(m), m.createdAt());
  }

  private static CountedTender tender(TenderType t) {
    return new CountedTender(t.id(), TenderType.CODE.get(t), TenderType.NAME.get(t), TenderType.KIND.get(t),
        TenderType.GL_ACCOUNT_ID.get(t));
  }
}
