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
import com.lesconstructionssapete.stempyerpserver.platform.db.Jdbc;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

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
  public record NewPrice(long companyId, long productId, PriceType priceType, BigDecimal unitPrice,
      LocalDate startsOn, PriceSource sourceType, Long sourceId, Instant createdAt, long createdBy) {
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
    List<Object> params = new ArrayList<>();
    params.add(companyId);
    params.addAll(productIds);
    return Jdbc.queryList(uow, """
        SELECT id, product_id, unit_price, starts_on, ends_on, source_type, source_id FROM product_prices
        WHERE company_id = ? AND price_type = 'REGULAR' AND product_id IN (""" + marks(productIds.size())
        + ") ORDER BY product_id, starts_on, id",
        rs -> new PriceRow(rs.getLong("id"), rs.getLong("product_id"), rs.getBigDecimal("unit_price"),
            rs.getObject("starts_on", LocalDate.class), rs.getObject("ends_on", LocalDate.class),
            PriceSource.valueOf(rs.getString("source_type")), rs.getObject("source_id", Long.class)),
        params.toArray());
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
    Jdbc.update(uow, """
        INSERT INTO product_prices (company_id, product_id, price_type, unit_price, starts_on, source_type,
                                    source_id, created_at, created_by)
        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)""",
        p.companyId(), p.productId(), p.priceType(), p.unitPrice(), p.startsOn(), p.sourceType(), p.sourceId(),
        p.createdAt(), p.createdBy());
  }

  /** The company's time zone (an IANA id), if the company exists. */
  public Optional<String> companyTimeZone(UnitOfWork uow, long companyId) {
    return Jdbc.queryFirst(uow, "SELECT time_zone FROM companies WHERE id = ?", rs -> rs.getString(1), companyId);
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

  public List<ChangeLineRow> changeLines(UnitOfWork uow, long changeId) {
    return Jdbc.queryList(uow, """
        SELECT id, line_no, product_id, new_price FROM price_change_lines
        WHERE change_id = ? AND deleted_at IS NULL ORDER BY line_no, id""",
        rs -> new ChangeLineRow(rs.getLong("id"), rs.getLong("line_no"), rs.getLong("product_id"),
            rs.getBigDecimal("new_price")),
        changeId);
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
    return Jdbc.update(uow, """
        UPDATE price_changes SET status = 'APPROVED', change_no = ?, approved_at = ?, approved_by = ?,
          updated_at = ?, updated_by = ?, version = version + 1
        WHERE id = ? AND company_id = ? AND version = ? AND status = 'DRAFT' AND deleted_at IS NULL""",
        a.changeNo(), a.at(), a.userId(), a.at(), a.userId(), a.id(), a.companyId(), a.version());
  }

  /** The approved change is called off; 0 when it is no longer approved. */
  public int markCancelled(UnitOfWork uow, long id, Instant at, long userId) {
    return Jdbc.update(uow, """
        UPDATE price_changes SET status = 'CANCELLED', cancelled_at = ?, cancelled_by = ?, updated_at = ?,
          updated_by = ?, version = version + 1
        WHERE id = ? AND status = 'APPROVED' AND deleted_at IS NULL""",
        at, userId, at, userId, id);
  }

  /** The approved change took effect; 0 when it is no longer approved. */
  public int markApplied(UnitOfWork uow, long id, Instant at, long userId) {
    return Jdbc.update(uow, """
        UPDATE price_changes SET status = 'APPLIED', applied_at = ?, updated_at = ?, updated_by = ?,
          version = version + 1
        WHERE id = ? AND status = 'APPROVED' AND deleted_at IS NULL""",
        at, at, userId, id);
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
  public record ReasonRow(String code, String name, ReasonKind kind, boolean isEnabled) {
  }

  public List<ReasonRow> reasonCodes(UnitOfWork uow, long companyId, Collection<String> codes) {
    if (codes.isEmpty()) {
      return List.of();
    }
    List<Object> params = new ArrayList<>();
    params.add(companyId);
    params.addAll(codes);
    return Jdbc.queryList(uow, "SELECT code, name, kind, is_enabled FROM reason_codes"
        + " WHERE company_id = ? AND deleted_at IS NULL AND code IN ("
        + String.join(", ", Collections.nCopies(codes.size(), "?")) + ")",
        rs -> new ReasonRow(rs.getString("code"), rs.getString("name"), ReasonKind.valueOf(rs.getString("kind")),
            rs.getBoolean("is_enabled")),
        params.toArray());
  }

  /** The live, enabled discount limits of these roles of the company. */
  public List<Limits> discountLimits(UnitOfWork uow, long companyId, Collection<Long> roleIds) {
    if (roleIds.isEmpty()) {
      return List.of();
    }
    List<Object> params = new ArrayList<>();
    params.add(companyId);
    params.addAll(roleIds);
    return Jdbc.queryList(uow, """
        SELECT max_line_discount_percent, max_document_discount_percent, may_override_price,
               max_price_override_percent, may_sell_below_cost, may_use_historical_price, may_adjust_price
        FROM discount_limits WHERE company_id = ? AND deleted_at IS NULL AND is_enabled AND role_id IN ("""
        + String.join(", ", Collections.nCopies(roleIds.size(), "?")) + ")",
        rs -> new Limits(false, rs.getBigDecimal("max_line_discount_percent"),
            rs.getBigDecimal("max_document_discount_percent"), rs.getBoolean("may_override_price"),
            rs.getBigDecimal("max_price_override_percent"), rs.getBoolean("may_sell_below_cost"),
            rs.getBoolean("may_use_historical_price"), rs.getBoolean("may_adjust_price")),
        params.toArray());
  }
}
