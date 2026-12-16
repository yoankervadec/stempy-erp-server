package com.lesconstructionssapete.stempyerpserver.modules.pos;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.platform.db.Jdbc;
import com.lesconstructionssapete.stempyerpserver.platform.db.Timestamps;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/**
 * Drawer sessions, their cash movements and counts (pos_sessions,
 * pos_cash_movements, pos_session_counts; docs/ARCHITECTURE.md §33.3), and
 * what they read of registers, stores, tender types and the POS setup.
 */
public class PosSessionRepository {

  /** A live register and its live store. */
  public record TillRegister(long id, String code, String name, boolean isEnabled, boolean hasCashDrawer,
      Long cashAccountId, long storeId, String storeCode, String storeName, long storeSiteId,
      boolean storeIsEnabled, long walkInCustomerId, Long storeDimensionValueId) {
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
  public record SessionAccounts(Long safeAccountId, Long overShortAccountId, Long roundingAccountId) {
  }

  private static final String SESSION_COLUMNS = """
      id, version, register_id, session_no, status, workstation_id, business_date, opened_at,
      opened_by_employee_id, opening_float, float_from_safe, opening_journal_entry_id, closed_at,
      closed_by_employee_id, cash_expected, cash_counted, cash_over_short, closing_float, closing_journal_entry_id""";

  // ---- registers ----

  /** The live register on this workstation, with its store; lock: FOR UPDATE (both rows). */
  public Optional<TillRegister> registerOfWorkstation(UnitOfWork uow, long companyId, long workstationId,
      boolean lock) {
    return Jdbc.queryFirst(uow, """
        SELECT r.id, r.code, r.name, r.is_enabled, r.has_cash_drawer, r.cash_account_id, r.store_id,
               s.code AS store_code, s.name AS store_name, s.site_id, s.is_enabled AS store_is_enabled,
               s.walk_in_customer_id, s.gl_dimension_value_id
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
               s.walk_in_customer_id, s.gl_dimension_value_id
        FROM pos_registers r JOIN pos_stores s ON s.company_id = r.company_id AND s.id = r.store_id
        WHERE r.company_id = ? AND r.id = ?""",
        PosSessionRepository::register, companyId, registerId);
  }

  /** Whether the register ever had a session: then it can't be deleted. */
  public boolean hasSessions(UnitOfWork uow, long companyId, long registerId) {
    return Jdbc.queryFirst(uow, "SELECT 1 FROM pos_sessions WHERE company_id = ? AND register_id = ? LIMIT 1",
        rs -> true, companyId, registerId).isPresent();
  }

  // ---- sessions ----

  /** The register's OPEN session; lock: FOR UPDATE. */
  public Optional<StoredSession> openSession(UnitOfWork uow, long companyId, long registerId, boolean lock) {
    return Jdbc.queryFirst(uow, "SELECT " + SESSION_COLUMNS + " FROM pos_sessions"
        + " WHERE company_id = ? AND register_id = ? AND status = 'OPEN'" + (lock ? " FOR UPDATE" : ""),
        PosSessionRepository::session, companyId, registerId);
  }

  public Optional<StoredSession> session(UnitOfWork uow, long companyId, long id) {
    return Jdbc.queryFirst(uow, "SELECT " + SESSION_COLUMNS + " FROM pos_sessions WHERE company_id = ? AND id = ?",
        PosSessionRepository::session, companyId, id);
  }

  /** The register's last CLOSED session. */
  public Optional<StoredSession> lastClosed(UnitOfWork uow, long companyId, long registerId) {
    return Jdbc.queryFirst(uow, "SELECT " + SESSION_COLUMNS + " FROM pos_sessions"
        + " WHERE company_id = ? AND register_id = ? AND status = 'CLOSED' ORDER BY session_no DESC LIMIT 1",
        PosSessionRepository::session, companyId, registerId);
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
    Jdbc.update(uow, """
        UPDATE pos_sessions SET status = 'CLOSED', open_key = NULL, closed_at = ?, closed_by_employee_id = ?,
          cash_expected = ?, cash_counted = ?, cash_over_short = ?, closing_float = ?, closing_journal_entry_id = ?,
          version = version + 1, updated_at = ?, updated_by = ?
        WHERE company_id = ? AND id = ? AND status = 'OPEN'""",
        closedAt, employeeId, cashExpected, cashCounted, cashOverShort, closingFloat, journalEntryId, closedAt,
        userId, companyId, sessionId);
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
    return Jdbc.queryList(uow, """
        SELECT id, session_id, movement_no, kind, amount, gl_account_id, reason_code, note, employee_id,
               approved_by_employee_id, journal_entry_id, created_at
        FROM pos_cash_movements WHERE company_id = ? AND session_id = ? ORDER BY movement_no""",
        rs -> new StoredMovement(rs.getLong("id"), rs.getLong("session_id"), rs.getInt("movement_no"),
            CashMovementKind.valueOf(rs.getString("kind")), rs.getBigDecimal("amount"),
            rs.getObject("gl_account_id", Long.class), rs.getString("reason_code"), rs.getString("note"),
            rs.getLong("employee_id"), rs.getObject("approved_by_employee_id", Long.class),
            rs.getObject("journal_entry_id", Long.class),
            Timestamps.read(rs, "created_at")),
        companyId, sessionId);
  }

  public Optional<StoredMovement> movement(UnitOfWork uow, long companyId, long id) {
    return Jdbc.queryFirst(uow, """
        SELECT id, session_id, movement_no, kind, amount, gl_account_id, reason_code, note, employee_id,
               approved_by_employee_id, journal_entry_id, created_at
        FROM pos_cash_movements WHERE company_id = ? AND id = ?""",
        rs -> new StoredMovement(rs.getLong("id"), rs.getLong("session_id"), rs.getInt("movement_no"),
            CashMovementKind.valueOf(rs.getString("kind")), rs.getBigDecimal("amount"),
            rs.getObject("gl_account_id", Long.class), rs.getString("reason_code"), rs.getString("note"),
            rs.getLong("employee_id"), rs.getObject("approved_by_employee_id", Long.class),
            rs.getObject("journal_entry_id", Long.class),
            Timestamps.read(rs, "created_at")),
        companyId, id);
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
    return Jdbc.queryList(uow, """
        SELECT id, code, name, kind, gl_account_id FROM tender_types
        WHERE company_id = ? AND is_counted = TRUE AND is_enabled = TRUE AND deleted_at IS NULL
        ORDER BY sort_order, code""",
        rs -> new CountedTender(rs.getLong("id"), rs.getString("code"), rs.getString("name"),
            TenderKind.valueOf(rs.getString("kind")), rs.getObject("gl_account_id", Long.class)),
        companyId);
  }

  /** Tender types by id, enabled or not, deleted included: what a closed session's counts name. */
  public List<CountedTender> tenders(UnitOfWork uow, long companyId, List<Long> ids) {
    if (ids.isEmpty()) {
      return List.of();
    }
    String marks = String.join(", ", java.util.Collections.nCopies(ids.size(), "?"));
    Object[] params = new Object[ids.size() + 1];
    params[0] = companyId;
    for (int i = 0; i < ids.size(); i++) {
      params[i + 1] = ids.get(i);
    }
    return Jdbc.queryList(uow, "SELECT id, code, name, kind, gl_account_id FROM tender_types"
        + " WHERE company_id = ? AND id IN (" + marks + ") ORDER BY sort_order, code",
        rs -> new CountedTender(rs.getLong("id"), rs.getString("code"), rs.getString("name"),
            TenderKind.valueOf(rs.getString("kind")), rs.getObject("gl_account_id", Long.class)),
        params);
  }

  public SessionAccounts accounts(UnitOfWork uow, long companyId) {
    return Jdbc.queryFirst(uow, """
        SELECT safe_account_id, over_short_account_id, rounding_account_id FROM pos_setup
        WHERE company_id = ? AND deleted_at IS NULL""",
        rs -> new SessionAccounts(rs.getObject(1, Long.class), rs.getObject(2, Long.class),
            rs.getObject(3, Long.class)), companyId)
        .orElse(new SessionAccounts(null, null, null));
  }

  // ---- mapping ----

  private static TillRegister register(ResultSet rs) throws SQLException {
    return new TillRegister(rs.getLong("id"), rs.getString("code"), rs.getString("name"),
        rs.getBoolean("is_enabled"), rs.getBoolean("has_cash_drawer"), rs.getObject("cash_account_id", Long.class),
        rs.getLong("store_id"), rs.getString("store_code"), rs.getString("store_name"), rs.getLong("site_id"),
        rs.getBoolean("store_is_enabled"), rs.getLong("walk_in_customer_id"),
        rs.getObject("gl_dimension_value_id", Long.class));
  }

  private static StoredSession session(ResultSet rs) throws SQLException {
    return new StoredSession(rs.getLong("id"), rs.getLong("version"), rs.getLong("register_id"),
        rs.getInt("session_no"), SessionStatus.valueOf(rs.getString("status")), rs.getLong("workstation_id"),
        rs.getObject("business_date", LocalDate.class), Timestamps.read(rs, "opened_at"),
        rs.getLong("opened_by_employee_id"), rs.getBigDecimal("opening_float"), rs.getBigDecimal("float_from_safe"),
        rs.getObject("opening_journal_entry_id", Long.class), Timestamps.read(rs, "closed_at"),
        rs.getObject("closed_by_employee_id", Long.class), rs.getBigDecimal("cash_expected"),
        rs.getBigDecimal("cash_counted"), rs.getBigDecimal("cash_over_short"), rs.getBigDecimal("closing_float"),
        rs.getObject("closing_journal_entry_id", Long.class));
  }
}
