package com.lesconstructionssapete.stempyerpserver.modules.pricing;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.modules.pricing.PricingApi.Limits;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.PricingApi.ReasonKind;
import com.lesconstructionssapete.stempyerpserver.modules.company.Company;
import com.lesconstructionssapete.stempyerpserver.platform.db.Jdbc;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.query.Insert;
import com.lesconstructionssapete.stempyerpserver.platform.query.Select;
import com.lesconstructionssapete.stempyerpserver.platform.query.Update;
import com.lesconstructionssapete.stempyerpserver.platform.write.WriteContext;

/**
 * Dated prices and price changes beyond the document routes
 * (docs/ARCHITECTURE.md §32.2, §32.4): what lookups, approval and application
 * read and write. Raw JDBC, no rules.
 */
public class PricingRepository {

  /** A dated price. */
  public record PriceRow(long id, long productId, BigDecimal unitPrice, LocalDate startsOn, LocalDate endsOn,
      PriceSource sourceType, Long sourceId) {
  }

  /** A new dated price. */
  /** @param priceUnitId the unit unitPrice is per: the product's price unit */
  public record NewPrice(long companyId, long productId, PriceType priceType, BigDecimal unitPrice,
      long priceUnitId, LocalDate startsOn, PriceSource sourceType, Long sourceId, Instant createdAt, long createdBy) {
  }

  /** An approved change's new price for one product, not applied yet. */
  public record PendingPrice(long changeId, String changeNo, LocalDate effectiveDate, long productId,
      BigDecimal newPrice) {
  }

  /** A price change's header as approval and application read it. */
  public record ChangeRow(long id, long companyId, long version, PriceChangeStatus status, String changeNo,
      LocalDate effectiveDate) {
  }

  /** A price change's line as approval and application read it, in line order. */
  public record ChangeLineRow(long id, long lineNo, long productId, BigDecimal newPrice) {
  }

  /** Another approved change of the same date that changes one of the same products. */
  public record Conflict(String changeNo, long productId) {
  }

  /** An approved change whose date may have come, with its company's time zone. */
  public record DueChange(long id, long companyId, LocalDate effectiveDate, String timeZone) {
  }

  /** What approval writes on the header. */
  public record Approved(long id, long companyId, long version, String changeNo, Instant at, long userId) {
  }

  /** The regular prices of some products of the company, every row, by product then date. */
  public List<PriceRow> regularPrices(UnitOfWork uow, long companyId, Collection<Long> productIds) {
    if (productIds.isEmpty()) {
      return List.of();
    }
    return Select.from(ProductPrice.DEF)
        .where(ProductPrice.PRICE_TYPE.eq(PriceType.REGULAR))
        .where(ProductPrice.PRODUCT_ID.in(productIds))
        .orderBy(ProductPrice.PRODUCT_ID)
        .orderBy(ProductPrice.STARTS_ON)
        .orderBy(ProductPrice.ID)
        .list(uow, companyId).stream()
        .map(p -> new PriceRow(ProductPrice.ID.get(p), ProductPrice.PRODUCT_ID.get(p), ProductPrice.UNIT_PRICE.get(p),
            ProductPrice.STARTS_ON.get(p), ProductPrice.ENDS_ON.get(p), ProductPrice.SOURCE_TYPE.get(p),
            ProductPrice.SOURCE_ID.get(p)))
        .toList();
  }

  /**
   * The lines of approved changes (other than {@code exceptChangeId}) for
   * some products, effective on or before {@code date}, oldest first.
   */
  public List<PendingPrice> pendingPrices(UnitOfWork uow, long companyId, Collection<Long> productIds,
      LocalDate date, Long exceptChangeId) {
    if (productIds.isEmpty()) {
      return List.of();
    }
    List<Object> params = new ArrayList<>();
    params.add(companyId);
    params.add(date);
    params.add(exceptChangeId == null ? 0L : exceptChangeId);
    params.addAll(productIds);
    return Jdbc.queryList(uow, """
        SELECT c.id, c.change_no, c.effective_date, l.product_id, l.new_price
        FROM price_changes c JOIN price_change_lines l ON l.change_id = c.id AND l.deleted_at IS NULL
        WHERE c.company_id = ? AND c.status = 'APPROVED' AND c.deleted_at IS NULL AND c.effective_date <= ?
          AND c.id <> ? AND l.product_id IN (""" + marks(productIds.size()) + """
        ) ORDER BY c.effective_date, c.id, l.line_no, l.id""",
        rs -> new PendingPrice(rs.getLong("id"), rs.getString("change_no"),
            rs.getObject("effective_date", LocalDate.class), rs.getLong("product_id"),
            rs.getBigDecimal("new_price")),
        params.toArray());
  }

  /**
   * Ends the regular price in force on {@code date}: the day before when it
   * started earlier, else that same day (a correction made the day it took
   * effect: the newer row wins it).
   */
  public void closeRegularPrices(UnitOfWork uow, long companyId, long productId, LocalDate date) {
    Jdbc.update(uow, """
        UPDATE product_prices SET ends_on = CASE WHEN starts_on < ? THEN DATE_SUB(?, INTERVAL 1 DAY) ELSE ? END
        WHERE company_id = ? AND product_id = ? AND price_type = 'REGULAR' AND starts_on <= ?
          AND (ends_on IS NULL OR ends_on >= ?)""",
        date, date, date, companyId, productId, date, date);
  }

  public void insertPrice(UnitOfWork uow, NewPrice p) {
    Insert.into(ProductPrice.DEF)
        .set(ProductPrice.PRODUCT_ID, p.productId())
        .set(ProductPrice.PRICE_TYPE, p.priceType())
        .set(ProductPrice.UNIT_PRICE, p.unitPrice())
        .set(ProductPrice.PRICE_UNIT_ID, p.priceUnitId())
        .set(ProductPrice.STARTS_ON, p.startsOn())
        .set(ProductPrice.SOURCE_TYPE, p.sourceType())
        .set(ProductPrice.SOURCE_ID, p.sourceId())
        .set(ProductPrice.CREATED_AT, p.createdAt())
        .set(ProductPrice.CREATED_BY, p.createdBy())
        .run(uow, new WriteContext(p.companyId(), p.createdBy(), p.createdAt()));
  }

  /** The company's time zone (an IANA id), if the company exists. */
  public Optional<String> companyTimeZone(UnitOfWork uow, long companyId) {
    // Company.DEF is scoped by its id: the request's company is that row.
    return Select.from(Company.DEF).first(uow, companyId, Company.TIME_ZONE);
  }

  /** The live change, locked until the caller ends: two actions on one change run one after the other. */
  public Optional<ChangeRow> lockChange(UnitOfWork uow, long companyId, long id) {
    return Jdbc.queryFirst(uow, """
        SELECT id, company_id, version, status, change_no, effective_date FROM price_changes
        WHERE id = ? AND company_id = ? AND deleted_at IS NULL FOR UPDATE""",
        rs -> new ChangeRow(rs.getLong("id"), rs.getLong("company_id"), rs.getLong("version"),
            PriceChangeStatus.valueOf(rs.getString("status")), rs.getString("change_no"),
            rs.getObject("effective_date", LocalDate.class)),
        id, companyId);
  }

  public List<ChangeLineRow> changeLines(UnitOfWork uow, long companyId, long changeId) {
    return Select.from(PriceChangeLine.DEF)
        .where(PriceChangeLine.CHANGE_ID.eq(changeId))
        .orderBy(PriceChangeLine.LINE_NO)
        .orderBy(PriceChangeLine.DEF.id())
        .list(uow, companyId).stream()
        .map(l -> new ChangeLineRow(l.id(), PriceChangeLine.LINE_NO.get(l), PriceChangeLine.PRODUCT_ID.get(l),
            PriceChangeLine.NEW_PRICE.get(l)))
        .toList();
  }

  /** Other approved changes of the company on {@code date} that change one of {@code productIds}. */
  public List<Conflict> conflicts(UnitOfWork uow, long companyId, long changeId, LocalDate date,
      Collection<Long> productIds) {
    if (productIds.isEmpty()) {
      return List.of();
    }
    List<Object> params = new ArrayList<>();
    params.add(companyId);
    params.add(changeId);
    params.add(date);
    params.addAll(productIds);
    return Jdbc.queryList(uow, """
        SELECT c.change_no, l.product_id
        FROM price_changes c JOIN price_change_lines l ON l.change_id = c.id AND l.deleted_at IS NULL
        WHERE c.company_id = ? AND c.id <> ? AND c.status = 'APPROVED' AND c.deleted_at IS NULL
          AND c.effective_date = ? AND l.product_id IN (""" + marks(productIds.size()) + """
        ) ORDER BY c.change_no, l.product_id""",
        rs -> new Conflict(rs.getString(1), rs.getLong(2)), params.toArray());
  }

  /** The draft becomes approved; 0 when its version moved on or it is no longer a draft. */
  public int markApproved(UnitOfWork uow, Approved a) {
    return Update.of(PriceChange.DEF)
        .set(PriceChange.STATUS, PriceChangeStatus.APPROVED)
        .set(PriceChange.CHANGE_NO, a.changeNo())
        .set(PriceChange.APPROVED_AT, a.at())
        .set(PriceChange.APPROVED_BY, a.userId())
        .where(PriceChange.DEF.id().eq(a.id()))
        .where(PriceChange.DEF.versionField().eq(a.version()))
        .where(PriceChange.STATUS.eq(PriceChangeStatus.DRAFT))
        .run(uow, new WriteContext(a.companyId(), a.userId(), a.at()));
  }

  /** The approved change is called off; 0 when it is no longer approved. */
  public int markCancelled(UnitOfWork uow, WriteContext ctx, long id) {
    return Update.of(PriceChange.DEF)
        .set(PriceChange.STATUS, PriceChangeStatus.CANCELLED)
        .set(PriceChange.CANCELLED_AT, ctx.now())
        .set(PriceChange.CANCELLED_BY, ctx.userId())
        .where(PriceChange.DEF.id().eq(id))
        .where(PriceChange.STATUS.eq(PriceChangeStatus.APPROVED))
        .run(uow, ctx);
  }

  /** The approved change took effect; 0 when it is no longer approved. */
  public int markApplied(UnitOfWork uow, WriteContext ctx, long id) {
    return Update.of(PriceChange.DEF)
        .set(PriceChange.STATUS, PriceChangeStatus.APPLIED)
        .set(PriceChange.APPLIED_AT, ctx.now())
        .where(PriceChange.DEF.id().eq(id))
        .where(PriceChange.STATUS.eq(PriceChangeStatus.APPROVED))
        .run(uow, ctx);
  }

  /** A line as applied: the price it replaced and the change in percent. */
  public void markLineApplied(UnitOfWork uow, long lineId, BigDecimal replaced, BigDecimal changePercent) {
    Jdbc.update(uow, "UPDATE price_change_lines SET current_price = ?, change_percent = ? WHERE id = ?",
        replaced, changePercent, lineId);
  }

  /** Approved changes dated on or before {@code latest}, by company, date and id. */
  public List<DueChange> dueChanges(UnitOfWork uow, LocalDate latest) {
    return Jdbc.queryList(uow, """
        SELECT pc.id, pc.company_id, pc.effective_date, c.time_zone
        FROM price_changes pc JOIN companies c ON c.id = pc.company_id
        WHERE pc.status = 'APPROVED' AND pc.deleted_at IS NULL AND pc.effective_date <= ?
        ORDER BY pc.company_id, pc.effective_date, pc.id""",
        rs -> new DueChange(rs.getLong("id"), rs.getLong("company_id"),
            rs.getObject("effective_date", LocalDate.class), rs.getString("time_zone")),
        latest);
  }

  private static String marks(int n) {
    return String.join(", ", Collections.nCopies(n, "?"));
  }

  // ---- reason codes and limits (§32.5, §32.7) ----

  /** A live reason code. */
  public record ReasonRow(String code, String name, ReasonKind kind, boolean isEnabled, Long glAccountId) {
  }

  public List<ReasonRow> reasonCodes(UnitOfWork uow, long companyId, Collection<String> codes) {
    if (codes.isEmpty()) {
      return List.of();
    }
    return Select.from(ReasonCode.DEF).where(ReasonCode.CODE.in(codes)).list(uow, companyId).stream()
        .map(PricingRepository::reason).toList();
  }

  /** The live, enabled reason codes, by kind then code. */
  public List<ReasonRow> enabledReasonCodes(UnitOfWork uow, long companyId) {
    return Select.from(ReasonCode.DEF).where(ReasonCode.IS_ENABLED.eq(true))
        .orderBy(ReasonCode.KIND).orderBy(ReasonCode.CODE)
        .list(uow, companyId).stream().map(PricingRepository::reason).toList();
  }

  private static ReasonRow reason(ReasonCode r) {
    return new ReasonRow(ReasonCode.CODE.get(r), ReasonCode.NAME.get(r), ReasonCode.KIND.get(r),
        ReasonCode.IS_ENABLED.get(r), ReasonCode.GL_ACCOUNT_ID.get(r));
  }

  /** The live, enabled discount limits of these roles of the company. */
  public List<Limits> discountLimits(UnitOfWork uow, long companyId, Collection<Long> roleIds) {
    if (roleIds.isEmpty()) {
      return List.of();
    }
    return Select.from(DiscountLimit.DEF)
        .where(DiscountLimit.IS_ENABLED.eq(true))
        .where(DiscountLimit.ROLE_ID.in(roleIds))
        .list(uow, companyId).stream()
        .map(d -> new Limits(false, DiscountLimit.MAX_LINE_DISCOUNT_PERCENT.get(d),
            DiscountLimit.MAX_DOCUMENT_DISCOUNT_PERCENT.get(d), isTrue(DiscountLimit.MAY_OVERRIDE_PRICE.get(d)),
            DiscountLimit.MAX_PRICE_OVERRIDE_PERCENT.get(d), isTrue(DiscountLimit.MAY_SELL_BELOW_COST.get(d)),
            isTrue(DiscountLimit.MAY_USE_HISTORICAL_PRICE.get(d)), isTrue(DiscountLimit.MAY_ADJUST_PRICE.get(d))))
        .toList();
  }

  /** A NULL flag reads as false, as ResultSet.getBoolean read it. */
  private static boolean isTrue(Boolean b) {
    return Boolean.TRUE.equals(b);
  }
}
