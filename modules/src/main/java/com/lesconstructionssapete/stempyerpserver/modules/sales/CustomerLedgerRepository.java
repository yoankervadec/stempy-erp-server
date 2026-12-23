package com.lesconstructionssapete.stempyerpserver.modules.sales;

import java.math.BigDecimal;
import java.time.Instant;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.TreeSet;

import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesApi.RegisterSourceType;
import com.lesconstructionssapete.stempyerpserver.platform.db.Jdbc;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.query.Insert;
import com.lesconstructionssapete.stempyerpserver.platform.query.Select;
import com.lesconstructionssapete.stempyerpserver.platform.query.Update;
import com.lesconstructionssapete.stempyerpserver.platform.write.WriteContext;

/**
 * What the customer ledger writes (docs/ARCHITECTURE.md §33.6): entries, their
 * open amounts, and the applications between them (§33.15 step 7). No rules.
 */
public class CustomerLedgerRepository {

  /** An entry as applying to it needs it. */
  public record OpenEntry(long id, long customerId, BigDecimal amount, BigDecimal openAmount) {
  }

  /** A new entry, as written. {@code dueDate} null: the entry date. */
  public record NewEntry(long companyId, long customerId, LocalDate entryDate, LocalDate dueDate, LedgerEntryType type,
      BigDecimal amount, BigDecimal openAmount, RegisterSourceType sourceType, long sourceId, String sourceNo,
      Long customerOrderId, Long appliedToEntryId, Instant at, long userId) {
  }

  public long insert(UnitOfWork uow, NewEntry e) {
    return Insert.into(CustomerLedgerEntry.DEF)
        .set(CustomerLedgerEntry.CUSTOMER_ID, e.customerId())
        .set(CustomerLedgerEntry.ENTRY_DATE, e.entryDate())
        .set(CustomerLedgerEntry.DUE_DATE, e.dueDate() != null ? e.dueDate() : e.entryDate())
        .set(CustomerLedgerEntry.ENTRY_TYPE, e.type())
        .set(CustomerLedgerEntry.AMOUNT, e.amount())
        .set(CustomerLedgerEntry.OPEN_AMOUNT, e.openAmount())
        .set(CustomerLedgerEntry.SOURCE_TYPE, e.sourceType())
        .set(CustomerLedgerEntry.SOURCE_ID, e.sourceId())
        .set(CustomerLedgerEntry.SOURCE_NO, e.sourceNo())
        .set(CustomerLedgerEntry.CUSTOMER_ORDER_ID, e.customerOrderId())
        .set(CustomerLedgerEntry.APPLIED_TO_ENTRY_ID, e.appliedToEntryId())
        .run(uow, new WriteContext(e.companyId(), e.userId(), e.at()));
  }

  /** An entry of the company, locked until the caller ends: two applications to it run one after the other. */
  public Optional<OpenEntry> lock(UnitOfWork uow, long companyId, long id) {
    return Jdbc.queryFirst(uow, """
        SELECT id, customer_id, amount, open_amount FROM customer_ledger_entries
        WHERE company_id = ? AND id = ? FOR UPDATE""",
        rs -> new OpenEntry(rs.getLong("id"), rs.getLong("customer_id"), rs.getBigDecimal("amount"),
            rs.getBigDecimal("open_amount")),
        companyId, id);
  }

  /** The entry a document wrote (an invoice's, a credit note's), if any. */
  public Optional<Long> findBySource(UnitOfWork uow, long companyId, RegisterSourceType sourceType, long sourceId,
      LedgerEntryType type) {
    return Select.from(CustomerLedgerEntry.DEF)
        .where(CustomerLedgerEntry.SOURCE_TYPE.eq(sourceType))
        .where(CustomerLedgerEntry.SOURCE_ID.eq(sourceId))
        .where(CustomerLedgerEntry.ENTRY_TYPE.eq(type))
        .orderBy(CustomerLedgerEntry.DEF.id())
        .first(uow, companyId, CustomerLedgerEntry.DEF.id());
  }

  /**
   * What is open on a customer's ledger (§33.15 step 7), owed above zero.
   *
   * @param overdue       what is open and owed past its due date ({@code asOf} after it; none counted without one)
   * @param oldestDueDate the oldest due date of what is owed; null when nothing is
   * @param openEntries   the entries not settled, credits included
   */
  public record Balance(BigDecimal balance, BigDecimal overdue, LocalDate oldestDueDate, long openEntries) {
  }

  /**
   * @param current a locking read (FOR SHARE): the latest committed rows, not
   *                the transaction's snapshot, as a credit check that waited
   *                for the customer's lock needs
   */
  public Balance balance(UnitOfWork uow, long companyId, long customerId, LocalDate asOf, boolean current) {
    return Jdbc.queryFirst(uow, """
        SELECT COALESCE(SUM(open_amount), 0),
               COALESCE(SUM(CASE WHEN open_amount > 0 AND due_date < ? THEN open_amount END), 0),
               MIN(CASE WHEN open_amount > 0 THEN due_date END), COUNT(*)
        FROM customer_ledger_entries
        WHERE company_id = ? AND customer_id = ? AND open_amount <> 0 AND entry_type NOT IN ('DEPOSIT', 'DEPOSIT_RETURN')""" + (current ? " FOR SHARE" : ""),
        rs -> new Balance(rs.getBigDecimal(1), rs.getBigDecimal(2), rs.getObject(3, LocalDate.class), rs.getLong(4)),
        asOf, companyId, customerId).orElseThrow();
  }

  // ---- applications (§33.15 step 7) ----

  /** An entry as applying to it, or from it, needs it. */
  public record LedgerRow(long id, long customerId, LedgerEntryType type, LocalDate dueDate, BigDecimal amount,
      BigDecimal openAmount, RegisterSourceType sourceType, long sourceId) {

    public LedgerApplications.Open open() {
      return new LedgerApplications.Open(id, customerId, type, dueDate, openAmount);
    }
  }

  /**
   * A customer order's DEPOSIT entries with something open (§33.15 step
   * 9e), the oldest first; locked ({@code forUpdate}) in that order.
   */
  public List<LedgerRow> openDeposits(UnitOfWork uow, long companyId, long customerOrderId, boolean forUpdate) {
    return Jdbc.queryList(uow, "SELECT " + ROW_COLUMNS + " FROM customer_ledger_entries"
        + " WHERE company_id = ? AND customer_order_id = ? AND entry_type = 'DEPOSIT' AND open_amount <> 0"
        + " ORDER BY id" + (forUpdate ? " FOR UPDATE" : ""), CustomerLedgerRepository::row, companyId,
        customerOrderId);
  }

  /** An application; {@code inForce} false once undone. */
  public record ApplicationRow(long id, long customerId, long entryId, long appliedToEntryId, BigDecimal amount,
      boolean inForce) {
  }

  private static final String ROW_COLUMNS =
      "id, customer_id, entry_type, due_date, amount, open_amount, source_type, source_id";

  private static LedgerRow row(ResultSet rs) throws SQLException {
    return new LedgerRow(rs.getLong("id"), rs.getLong("customer_id"),
        LedgerEntryType.valueOf(rs.getString("entry_type")), rs.getObject("due_date", LocalDate.class),
        rs.getBigDecimal("amount"), rs.getBigDecimal("open_amount"),
        RegisterSourceType.valueOf(rs.getString("source_type")), rs.getLong("source_id"));
  }

  /**
   * Entries of the company in the order of their ids; those that don't exist
   * are left out. Locked ({@code forUpdate}) until the caller ends, one after
   * the other in that order, so two callers locking some of the same entries
   * never wait on each other in a circle.
   */
  public List<LedgerRow> rows(UnitOfWork uow, long companyId, Collection<Long> ids, boolean forUpdate) {
    List<LedgerRow> out = new ArrayList<>();
    for (long id : new TreeSet<>(ids)) {
      Jdbc.queryFirst(uow, "SELECT " + ROW_COLUMNS + " FROM customer_ledger_entries WHERE company_id = ? AND id = ?"
          + (forUpdate ? " FOR UPDATE" : ""), CustomerLedgerRepository::row, companyId, id).ifPresent(out::add);
    }
    return out;
  }

  /** The ids of the customer's entries open above zero ({@code positive}) or below; nothing locked. */
  public List<Long> openIds(UnitOfWork uow, long companyId, long customerId, boolean positive) {
    return Jdbc.queryList(uow, "SELECT id FROM customer_ledger_entries WHERE company_id = ? AND customer_id = ?"
        + " AND open_amount " + (positive ? "> 0" : "< 0") + " AND entry_type NOT IN ('DEPOSIT', 'DEPOSIT_RETURN')",
        rs -> rs.getLong(1), companyId, customerId);
  }

  /**
   * The applications in force with {@code entryId} on either side. Locking
   * ({@code forUpdate}) comes after the entries': whoever changes an
   * application holds both its entries first.
   */
  public List<ApplicationRow> applicationsOf(UnitOfWork uow, long companyId, long entryId, boolean forUpdate) {
    return Jdbc.queryList(uow, """
        SELECT id, customer_id, entry_id, applied_to_entry_id, amount, unapplied_at
        FROM customer_ledger_applications
        WHERE company_id = ? AND (entry_id = ? OR applied_to_entry_id = ?) AND unapplied_at IS NULL
        ORDER BY id""" + (forUpdate ? " FOR UPDATE" : ""),
        CustomerLedgerRepository::application, companyId, entryId, entryId);
  }

  /** One application of the company, undone or not; locked as {@link #applicationsOf} says. */
  public Optional<ApplicationRow> application(UnitOfWork uow, long companyId, long id, boolean forUpdate) {
    return Jdbc.queryFirst(uow, """
        SELECT id, customer_id, entry_id, applied_to_entry_id, amount, unapplied_at FROM customer_ledger_applications
        WHERE company_id = ? AND id = ?""" + (forUpdate ? " FOR UPDATE" : ""),
        CustomerLedgerRepository::application, companyId, id);
  }

  private static ApplicationRow application(ResultSet rs) throws SQLException {
    return new ApplicationRow(rs.getLong("id"), rs.getLong("customer_id"), rs.getLong("entry_id"),
        rs.getLong("applied_to_entry_id"), rs.getBigDecimal("amount"), rs.getObject("unapplied_at") == null);
  }

  public long insertApplication(UnitOfWork uow, WriteContext ctx, long customerId, long entryId,
      long appliedToEntryId, BigDecimal amount, LocalDate date) {
    return Insert.into(CustomerLedgerApplication.DEF)
        .set(CustomerLedgerApplication.CUSTOMER_ID, customerId)
        .set(CustomerLedgerApplication.ENTRY_ID, entryId)
        .set(CustomerLedgerApplication.APPLIED_TO_ENTRY_ID, appliedToEntryId)
        .set(CustomerLedgerApplication.AMOUNT, amount)
        .set(CustomerLedgerApplication.APPLICATION_DATE, date)
        .run(uow, ctx);
  }

  public void markUnapplied(UnitOfWork uow, WriteContext ctx, long applicationId) {
    Update.of(CustomerLedgerApplication.DEF)
        .set(CustomerLedgerApplication.UNAPPLIED_AT, ctx.now())
        .set(CustomerLedgerApplication.UNAPPLIED_BY, ctx.userId())
        .where(CustomerLedgerApplication.DEF.id().eq(applicationId))
        .run(uow, ctx);
  }

  public void updateOpen(UnitOfWork uow, WriteContext ctx, long id, BigDecimal openAmount) {
    Update.of(CustomerLedgerEntry.DEF)
        .set(CustomerLedgerEntry.OPEN_AMOUNT, openAmount)
        .where(CustomerLedgerEntry.DEF.id().eq(id))
        .run(uow, ctx);
  }
  // ---- statements and the ageing (§33.15 step 7b2) ----

  /** What the customer owed at the start of {@code date}: the amounts of their entries dated before it. */
  public BigDecimal balanceBefore(UnitOfWork uow, long companyId, long customerId, LocalDate date) {
    return Jdbc.queryFirst(uow, """
        SELECT COALESCE(SUM(amount), 0) FROM customer_ledger_entries
        WHERE company_id = ? AND customer_id = ? AND entry_date < ? AND entry_type NOT IN ('DEPOSIT', 'DEPOSIT_RETURN')""",
        rs -> rs.getBigDecimal(1), companyId, customerId, date).orElseThrow();
  }

  /** The customer's entries dated {@code from} to {@code to}, by date then id. */
  public List<StatementLines.Entry> entriesBetween(UnitOfWork uow, long companyId, long customerId, LocalDate from,
      LocalDate to) {
    return Jdbc.queryList(uow, """
        SELECT id, entry_date, due_date, entry_type, source_no, amount FROM customer_ledger_entries
        WHERE company_id = ? AND customer_id = ? AND entry_date BETWEEN ? AND ? AND entry_type NOT IN ('DEPOSIT', 'DEPOSIT_RETURN')
        ORDER BY entry_date, id""",
        rs -> new StatementLines.Entry(rs.getLong("id"), rs.getObject("entry_date", LocalDate.class),
            rs.getObject("due_date", LocalDate.class), LedgerEntryType.valueOf(rs.getString("entry_type")),
            rs.getString("source_no"), rs.getBigDecimal("amount")),
        companyId, customerId, from, to);
  }

  /** The balance of each customer whose entries dated up to {@code date} don't add up to zero. */
  public Map<Long, BigDecimal> balancesAt(UnitOfWork uow, long companyId, LocalDate date) {
    Map<Long, BigDecimal> out = new LinkedHashMap<>();
    Jdbc.queryList(uow, """
        SELECT customer_id, SUM(amount) FROM customer_ledger_entries
        WHERE company_id = ? AND entry_date <= ? AND entry_type NOT IN ('DEPOSIT', 'DEPOSIT_RETURN')
        GROUP BY customer_id HAVING SUM(amount) <> 0 ORDER BY customer_id""",
        rs -> Map.entry(rs.getLong(1), rs.getBigDecimal(2)), companyId, date)
        .forEach(e -> out.put(e.getKey(), e.getValue()));
    return out;
  }

  /** An entry open at the end of a day, and how much of it. */
  public record OpenAt(long entryId, long customerId, LocalDate dueDate, BigDecimal open) {
  }

  /**
   * The entries open at the end of {@code asOf}, rebuilt from the entries
   * dated up to it and the applications in force then: an application counts
   * from its date (once both its entries exist) until it was undone. Undone
   * means {@code unapplied_at} before {@code undoneBefore} (the start of the
   * next day, UTC as stored), or its payment reversed by a reversal dated up
   * to {@code asOf}: a reversal undoes the payment's applications when it is
   * made, but takes effect on its own date. {@code customerId} null: every
   * customer. By customer, due date, id.
   */
  public List<OpenAt> openAt(UnitOfWork uow, long companyId, Long customerId, LocalDate asOf,
      LocalDateTime undoneBefore) {
    // text blocks joined: each part keeps a space at the join
    String customer = customerId == null ? " " : " AND a.customer_id = ? ";
    List<Object> params = new ArrayList<>(List.of(companyId));
    if (customerId != null) {
      params.add(customerId);
    }
    params.addAll(List.of(asOf, asOf, asOf, undoneBefore, asOf, companyId));
    if (customerId != null) {
      params.add(customerId);
    }
    params.add(asOf);
    return Jdbc.queryList(uow, """
        WITH applied AS (
          SELECT a.entry_id, a.applied_to_entry_id, a.amount
          FROM customer_ledger_applications a
          JOIN customer_ledger_entries x ON x.company_id = a.company_id AND x.id = a.entry_id
          JOIN customer_ledger_entries y ON y.company_id = a.company_id AND y.id = a.applied_to_entry_id
          WHERE a.company_id = ?""" + customer + """
           AND a.application_date <= ? AND x.entry_date <= ? AND y.entry_date <= ?
           AND (a.unapplied_at IS NULL OR a.unapplied_at >= ?)
           AND NOT EXISTS (
             SELECT 1 FROM customer_ledger_entries r
             WHERE r.company_id = a.company_id AND r.entry_type = 'PAYMENT_REVERSAL' AND r.entry_date <= ?
               AND r.id <> a.entry_id AND r.id <> a.applied_to_entry_id
               AND ((x.entry_type = 'PAYMENT' AND r.source_type = x.source_type AND r.source_id = x.source_id)
                 OR (y.entry_type = 'PAYMENT' AND r.source_type = y.source_type AND r.source_id = y.source_id)))
        ), touched AS (
          SELECT entry_id AS eid, amount FROM applied
          UNION ALL
          SELECT applied_to_entry_id, amount FROM applied
        ), settled AS (
          SELECT eid, SUM(amount) AS amount FROM touched GROUP BY eid
        )
        SELECT o.id, o.customer_id, o.due_date, o.open_at FROM (
          SELECT e.id, e.customer_id, e.due_date, e.amount - SIGN(e.amount) * COALESCE(s.amount, 0) AS open_at
          FROM customer_ledger_entries e
          LEFT JOIN settled s ON s.eid = e.id
          WHERE e.company_id = ?""" + customer.replace("a.", "e.") + """
           AND e.entry_date <= ? AND e.entry_type NOT IN ('DEPOSIT', 'DEPOSIT_RETURN')
        ) o
        WHERE o.open_at <> 0
        ORDER BY o.customer_id, o.due_date, o.id""",
        rs -> new OpenAt(rs.getLong(1), rs.getLong(2), rs.getObject(3, LocalDate.class), rs.getBigDecimal(4)),
        params.toArray());
  }

  /** The company's default language ("fr", "en"), what a customer without one reads. */
  public Optional<String> companyLanguage(UnitOfWork uow, long companyId) {
    return Jdbc.queryFirst(uow, "SELECT default_language FROM companies WHERE id = ?", rs -> rs.getString(1),
        companyId);
  }
}
