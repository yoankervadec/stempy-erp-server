package com.lesconstructionssapete.stempyerpserver.modules.gl;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;

import com.lesconstructionssapete.stempyerpserver.modules.company.Company;

import com.lesconstructionssapete.stempyerpserver.platform.db.Jdbc;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.query.Insert;
import com.lesconstructionssapete.stempyerpserver.platform.query.Select;
import com.lesconstructionssapete.stempyerpserver.platform.query.Update;
import com.lesconstructionssapete.stempyerpserver.platform.write.WriteContext;

/** SQL for gl_journal_entries and gl_journal_lines. */
public class JournalRepository {

  private static StoredEntry entry(JournalEntry e) {
    return new StoredEntry(JournalEntry.ID.get(e), JournalEntry.COMPANY_ID.get(e), JournalEntry.ENTRY_NO.get(e),
        JournalEntry.POSTING_DATE.get(e), JournalEntry.PERIOD_ID.get(e), JournalEntry.DESCRIPTION.get(e),
        JournalEntry.SOURCE_TYPE.get(e), JournalEntry.SOURCE_ID.get(e), JournalEntry.SOURCE_NO.get(e),
        JournalEntry.REVERSAL_OF_ID.get(e), JournalEntry.REVERSED_BY_ID.get(e), JournalEntry.CURRENCY_CODE.get(e),
        JournalEntry.TOTAL.get(e), JournalEntry.POSTED_AT.get(e), JournalEntry.POSTED_BY.get(e));
  }

  /** The company's base currency (companies.base_currency_code). */
  public Optional<String> companyCurrency(UnitOfWork uow, long companyId) {
    // Company.DEF is scoped by its id: the request's company is that row.
    return Select.from(Company.DEF).first(uow, companyId, Company.BASE_CURRENCY_CODE);
  }

  /** The entry, posted by the context's user at its time. */
  public long insertEntry(UnitOfWork uow, WriteContext ctx, String entryNo, LocalDate postingDate, long periodId,
      String description, String sourceType, Long sourceId, String sourceNo, Long reversalOfId, String currency,
      BigDecimal total) {
    return Insert.into(JournalEntry.DEF)
        .set(JournalEntry.ENTRY_NO, entryNo)
        .set(JournalEntry.POSTING_DATE, postingDate)
        .set(JournalEntry.PERIOD_ID, periodId)
        .set(JournalEntry.DESCRIPTION, description)
        .set(JournalEntry.SOURCE_TYPE, sourceType)
        .set(JournalEntry.SOURCE_ID, sourceId)
        .set(JournalEntry.SOURCE_NO, sourceNo)
        .set(JournalEntry.REVERSAL_OF_ID, reversalOfId)
        .set(JournalEntry.CURRENCY_CODE, currency)
        .set(JournalEntry.TOTAL, total)
        .set(JournalEntry.POSTED_AT, ctx.now())
        .set(JournalEntry.POSTED_BY, ctx.userId())
        .run(uow, ctx);
  }

  /** The entry's lines, numbered from 1 in order, in one batch; their creator and time are the entry's. */
  public void insertLines(UnitOfWork uow, WriteContext ctx, long entryId, LocalDate postingDate,
      List<PostingLine> lines) {
    List<Integer> numbers = IntStream.rangeClosed(1, lines.size()).boxed().toList();
    Insert.into(JournalLine.DEF)
        .set(JournalLine.ENTRY_ID, entryId)
        .set(JournalLine.POSTING_DATE, postingDate)
        .set(JournalLine.CREATED_AT, ctx.now())
        .set(JournalLine.CREATED_BY, ctx.userId())
        .runAll(uow, ctx, numbers, (row, n) -> {
          PostingLine line = lines.get(n - 1);
          row.set(JournalLine.LINE_NO, (long) n)
              .set(JournalLine.ACCOUNT_ID, line.accountId())
              .set(JournalLine.DEBIT, line.debit())
              .set(JournalLine.CREDIT, line.credit())
              .set(JournalLine.DESCRIPTION, line.description())
              .set(JournalLine.DIMENSION_SET_ID, line.dimensionSetId());
        });
  }

  public Optional<StoredEntry> find(UnitOfWork uow, long companyId, long id) {
    return Select.from(JournalEntry.DEF).where(JournalEntry.ID.eq(id)).first(uow, companyId)
        .map(JournalRepository::entry);
  }

  /** Locks the entry until the transaction ends: two reversals of it can't race. */
  public Optional<StoredEntry> findForUpdate(UnitOfWork uow, long companyId, long id) {
    return Select.from(JournalEntry.DEF).where(JournalEntry.ID.eq(id)).forUpdate().first(uow, companyId)
        .map(JournalRepository::entry);
  }

  public List<StoredLine> lines(UnitOfWork uow, long entryId) {
    return Jdbc.queryList(uow, """
        SELECT l.line_no, l.account_id, a.account_no, a.name, l.debit, l.credit, l.description, l.dimension_set_id
          FROM gl_journal_lines l JOIN gl_accounts a ON a.id = l.account_id
         WHERE l.entry_id = ? ORDER BY l.line_no""",
        rs -> new StoredLine(rs.getInt(1), rs.getLong(2), rs.getString(3), rs.getString(4), rs.getBigDecimal(5),
            rs.getBigDecimal(6), rs.getString(7), rs.getObject(8, Long.class)),
        entryId);
  }

  /**
   * The company's entries, newest posting date first (then newest number).
   *
   * @param from       null: no lower bound
   * @param to         null: no upper bound
   * @param sourceType null: any
   */
  public List<StoredEntry> list(UnitOfWork uow, long companyId, LocalDate from, LocalDate to, String sourceType,
      int limit, int offset) {
    Select<JournalEntry> entries = Select.from(JournalEntry.DEF);
    if (from != null) {
      entries.where(JournalEntry.POSTING_DATE.ge(from));
    }
    if (to != null) {
      entries.where(JournalEntry.POSTING_DATE.le(to));
    }
    if (sourceType != null) {
      entries.where(JournalEntry.SOURCE_TYPE.eq(sourceType));
    }
    return entries.orderByDesc(JournalEntry.POSTING_DATE).orderByDesc(JournalEntry.ID).limit(limit).offset(offset)
        .list(uow, companyId).stream().map(JournalRepository::entry).toList();
  }

  /** Links an entry to its reversal; false if it was already reversed. */
  public boolean setReversedBy(UnitOfWork uow, WriteContext ctx, long id, long reversalId) {
    return Update.of(JournalEntry.DEF)
        .set(JournalEntry.REVERSED_BY_ID, reversalId)
        .where(JournalEntry.ID.eq(id))
        .where(JournalEntry.REVERSED_BY_ID.isNull())
        .run(uow, ctx) == 1;
  }
}
