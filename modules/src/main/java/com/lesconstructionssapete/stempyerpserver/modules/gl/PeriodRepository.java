package com.lesconstructionssapete.stempyerpserver.modules.gl;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.modules.company.Company;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.query.Insert;
import com.lesconstructionssapete.stempyerpserver.platform.query.Select;
import com.lesconstructionssapete.stempyerpserver.platform.query.Update;
import com.lesconstructionssapete.stempyerpserver.platform.write.WriteContext;

/** SQL for gl_fiscal_years and gl_periods. */
public class PeriodRepository {

  private static StoredPeriod period(Period p) {
    return new StoredPeriod(Period.ID.get(p), Period.COMPANY_ID.get(p), Period.FISCAL_YEAR_ID.get(p),
        Period.PERIOD_NO.get(p).intValue(), Period.START_DATE.get(p), Period.END_DATE.get(p), Period.STATUS.get(p),
        Period.VERSION.get(p).intValue(), Period.STATUS_CHANGED_AT.get(p), Period.STATUS_CHANGED_BY.get(p));
  }

  private static StoredFiscalYear year(FiscalYear y) {
    return new StoredFiscalYear(FiscalYear.ID.get(y), FiscalYear.COMPANY_ID.get(y), FiscalYear.START_DATE.get(y),
        FiscalYear.END_DATE.get(y), FiscalYear.CREATED_AT.get(y), FiscalYear.CREATED_BY.get(y));
  }

  private static Select<Period> periodById(long id) {
    return Select.from(Period.DEF).where(Period.ID.eq(id));
  }

  /**
   * Locks the company row until the transaction ends: fiscal years of one
   * company are created one at a time, so two first years can't both start.
   */
  public boolean lockCompany(UnitOfWork uow, long companyId) {
    // Company.DEF is scoped by its id: the request's company is that row.
    return Select.from(Company.DEF).forUpdate().exists(uow, companyId);
  }

  /** The company's latest fiscal year. */
  public Optional<StoredFiscalYear> lastFiscalYear(UnitOfWork uow, long companyId) {
    return Select.from(FiscalYear.DEF).orderByDesc(FiscalYear.START_DATE).first(uow, companyId)
        .map(PeriodRepository::year);
  }

  public List<StoredFiscalYear> fiscalYears(UnitOfWork uow, long companyId) {
    return Select.from(FiscalYear.DEF).orderBy(FiscalYear.START_DATE).list(uow, companyId).stream()
        .map(PeriodRepository::year).toList();
  }

  public long insertFiscalYear(UnitOfWork uow, WriteContext ctx, LocalDate start, LocalDate end) {
    return Insert.into(FiscalYear.DEF)
        .set(FiscalYear.START_DATE, start)
        .set(FiscalYear.END_DATE, end)
        .set(FiscalYear.CREATED_AT, ctx.now())
        .set(FiscalYear.CREATED_BY, ctx.userId())
        .run(uow, ctx);
  }

  /** A period to create: its number in the year and its dates. */
  public record NewPeriod(int periodNo, LocalDate start, LocalDate end) {
  }

  /** The year's periods, open, in one batch. */
  public void insertPeriods(UnitOfWork uow, WriteContext ctx, long fiscalYearId, List<NewPeriod> periods) {
    Insert.into(Period.DEF)
        .set(Period.FISCAL_YEAR_ID, fiscalYearId)
        .set(Period.STATUS, PeriodStatus.OPEN)
        .set(Period.CREATED_AT, ctx.now())
        .set(Period.CREATED_BY, ctx.userId())
        .runAll(uow, ctx, periods, (row, p) -> row
            .set(Period.PERIOD_NO, (long) p.periodNo())
            .set(Period.START_DATE, p.start())
            .set(Period.END_DATE, p.end()));
  }

  /** Every period of the company, by date. */
  public List<StoredPeriod> periods(UnitOfWork uow, long companyId) {
    return Select.from(Period.DEF).orderBy(Period.START_DATE).list(uow, companyId).stream()
        .map(PeriodRepository::period).toList();
  }

  public Optional<StoredPeriod> findPeriod(UnitOfWork uow, long companyId, long id) {
    return periodById(id).first(uow, companyId).map(PeriodRepository::period);
  }

  /**
   * Locks the period until the transaction ends. Posting reads it FOR SHARE,
   * so a close waits for entries being posted into it, and the reverse.
   */
  public Optional<StoredPeriod> findPeriodForUpdate(UnitOfWork uow, long companyId, long id) {
    return periodById(id).forUpdate().first(uow, companyId).map(PeriodRepository::period);
  }

  /** The status, changed by the context's user at its time; the version moves on. */
  public void setStatus(UnitOfWork uow, WriteContext ctx, long id, PeriodStatus status) {
    Update.of(Period.DEF)
        .set(Period.STATUS, status)
        .set(Period.STATUS_CHANGED_AT, ctx.now())
        .set(Period.STATUS_CHANGED_BY, ctx.userId())
        .where(Period.ID.eq(id))
        .run(uow, ctx);
  }

  /**
   * The company's period containing {@code date}, read with a shared lock
   * (FOR SHARE) until the transaction ends: a close (FOR UPDATE) waits for the
   * entries being posted into it, and a posting never lands in a period that
   * closed under it.
   */
  public Optional<StoredPeriod> findPeriodForPosting(UnitOfWork uow, long companyId, LocalDate date) {
    return Select.from(Period.DEF)
        .where(Period.START_DATE.le(date))
        .where(Period.END_DATE.ge(date))
        .forShare()
        .first(uow, companyId)
        .map(PeriodRepository::period);
  }
}
