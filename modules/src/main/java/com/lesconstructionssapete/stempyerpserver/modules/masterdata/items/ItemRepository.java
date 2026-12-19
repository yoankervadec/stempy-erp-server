package com.lesconstructionssapete.stempyerpserver.modules.masterdata.items;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemsApi.CodeMatch;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemsApi.ProductInfo;
import com.lesconstructionssapete.stempyerpserver.platform.db.Jdbc;
import com.lesconstructionssapete.stempyerpserver.platform.db.Timestamps;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.query.Select;
import com.lesconstructionssapete.stempyerpserver.platform.query.Update;
import com.lesconstructionssapete.stempyerpserver.platform.write.WriteContext;

/**
 * What the items module reads and writes beyond the generic routes. No rules.
 * Single-table reads and server writes go through Select / Update; joins stay
 * hand-written SQL.
 */
public class ItemRepository {

  /** The live products of the company among {@code ids} (at most a document's lines). */
  public List<ProductInfo> findProducts(UnitOfWork uow, long companyId, Collection<Long> ids) {
    if (ids.isEmpty()) {
      return List.of();
    }
    List<Object> params = new ArrayList<>();
    params.add(companyId);
    params.addAll(ids);
    return Jdbc.queryList(uow, """
        SELECT p.id, p.product_no, p.name, p.type, p.unit_of_measure_id, p.unit_amount, p.currency_id,
               cu.code AS currency_code, p.product_category_id, p.tax_category_code, p.unit_cost, p.is_enabled,
               (SELECT b.barcode FROM product_barcodes b
                WHERE b.product_id = p.id AND b.is_primary AND b.deleted_at IS NULL LIMIT 1) AS primary_barcode
        FROM products p JOIN currencies cu ON cu.id = p.currency_id AND cu.company_id = p.company_id
        WHERE p.company_id = ? AND p.deleted_at IS NULL AND p.id IN ("""
        + String.join(", ", Collections.nCopies(ids.size(), "?")) + ")",
        rs -> new ProductInfo(rs.getLong("id"), rs.getString("product_no"), rs.getString("name"),
            rs.getLong("unit_of_measure_id"), rs.getBigDecimal("unit_amount"), rs.getLong("currency_id"),
            rs.getString("currency_code"), rs.getLong("product_category_id"), rs.getString("tax_category_code"),
            ProductType.valueOf(rs.getString("type")),
            rs.getBigDecimal("unit_cost"), rs.getBoolean("is_enabled"), rs.getString("primary_barcode")),
        params.toArray());
  }

  /**
   * The enabled live products of a category, by product number, at most
   * {@code limit} of them (a price change takes 1000 lines).
   */
  public List<Long> findCategoryProductIds(UnitOfWork uow, long companyId, long categoryId, int limit) {
    return Select.from(Product.DEF)
        .where(Product.PRODUCT_CATEGORY_ID.eq(categoryId))
        .where(Product.IS_ENABLED.eq(true))
        .orderBy(Product.PRODUCT_NO)
        .limit(limit)
        .list(uow, companyId, Product.DEF.id());
  }

  /** The live product's unit_amount, locked until the caller ends; empty when it isn't one of the company's. */
  public Optional<BigDecimal> lockUnitAmount(UnitOfWork uow, long companyId, long productId) {
    return Select.from(Product.DEF)
        .where(Product.DEF.id().eq(productId))
        .forUpdate()
        .first(uow, companyId, Product.UNIT_AMOUNT);
  }

  /** The current price of a live product, as a write by the server (version, updated_at / updated_by move on). */
  public void setUnitAmount(UnitOfWork uow, WriteContext ctx, long productId, BigDecimal unitAmount) {
    Update.of(Product.DEF)
        .set(Product.UNIT_AMOUNT, unitAmount)
        .where(Product.DEF.id().eq(productId))
        .run(uow, ctx);
  }

  /** The company's live currencies row of its base currency (companies.base_currency_code), if there is one. */
  public Optional<Long> findBaseCurrencyId(UnitOfWork uow, long companyId) {
    return Jdbc.queryFirst(uow, """
        SELECT cu.id FROM companies c JOIN currencies cu ON cu.company_id = c.id AND cu.code = c.base_currency_code
        WHERE c.id = ? AND cu.deleted_at IS NULL""", rs -> rs.getLong("id"), companyId);
  }

  // ---- barcodes (docs/ARCHITECTURE.md §32.8) ----

  /** The product number owning a live barcode with this lookup key, other than {@code excludeId}. */
  public Optional<String> findBarcodeOwner(UnitOfWork uow, long companyId, String lookupKey, Long excludeId) {
    return Jdbc.queryFirst(uow, """
        SELECT p.product_no FROM product_barcodes b JOIN products p ON p.id = b.product_id
        WHERE b.company_id = ? AND b.lookup_key = ? AND b.deleted_at IS NULL AND b.id <> ?""",
        rs -> rs.getString(1), companyId, lookupKey, excludeId == null ? 0L : excludeId);
  }

  /** A barcode of the company, live or deleted. */
  public Optional<ProductBarcode> findBarcode(UnitOfWork uow, long companyId, long id) {
    return Select.from(ProductBarcode.DEF)
        .includeDeleted()
        .where(ProductBarcode.DEF.id().eq(id))
        .first(uow, companyId);
  }

  /** The product's live barcodes, oldest first, locked until the caller ends. */
  public List<ProductBarcode> lockBarcodes(UnitOfWork uow, long companyId, long productId) {
    return Select.from(ProductBarcode.DEF)
        .where(ProductBarcode.PRODUCT_ID.eq(productId))
        .orderBy(ProductBarcode.DEF.id())
        .forUpdate()
        .list(uow, companyId);
  }

  /** Sets is_primary of a live barcode, as a write by the server (version, updated_at / updated_by move on). */
  public void setPrimary(UnitOfWork uow, WriteContext ctx, long id, boolean primary) {
    Update.of(ProductBarcode.DEF)
        .set(ProductBarcode.IS_PRIMARY, primary)
        .where(ProductBarcode.DEF.id().eq(id))
        .run(uow, ctx);
  }

  /** Soft-deletes a live barcode, as a write by the server. */
  public void deleteBarcode(UnitOfWork uow, WriteContext ctx, long id) {
    Update.softDelete(ProductBarcode.DEF)
        .where(ProductBarcode.DEF.id().eq(id))
        .run(uow, ctx);
  }

  /**
   * What a scanned or typed code is: a live barcode of a live product (by its
   * lookup key), else a live product's number.
   */
  public Optional<CodeMatch> findByCode(UnitOfWork uow, long companyId, String code) {
    Optional<CodeMatch> barcode = Jdbc.queryFirst(uow, """
        SELECT b.product_id, b.quantity, b.barcode FROM product_barcodes b
        JOIN products p ON p.id = b.product_id AND p.deleted_at IS NULL
        WHERE b.company_id = ? AND b.lookup_key = ? AND b.deleted_at IS NULL AND b.is_enabled""",
        rs -> new CodeMatch(rs.getLong("product_id"), rs.getBigDecimal("quantity"), rs.getString("barcode")),
        companyId, Gtin.lookupKey(code));
    if (barcode.isPresent()) {
      return barcode;
    }
    return Select.from(Product.DEF)
        .where(Product.PRODUCT_NO.eq(code))
        .first(uow, companyId, Product.DEF.id())
        .map(id -> new CodeMatch(id, BigDecimal.ONE, null));
  }

  /**
   * The register catalog (docs/ARCHITECTURE.md §33.17): the company's products
   * changed after (changedAt, id), deleted and disabled ones included, in that
   * order, at most {@code limit}.
   */
  public List<ItemsApi.CatalogProduct> changedProducts(UnitOfWork uow, long companyId, Instant after, long afterId,
      int limit) {
    return Jdbc.queryList(uow, """
        SELECT p.id, p.product_no, p.name, p.type, p.unit_of_measure_id, u.code AS unit_code, p.tax_category_code,
               p.is_enabled, p.deleted_at IS NOT NULL AS is_deleted, p.updated_at
        FROM products p JOIN units_of_measure u ON u.company_id = p.company_id AND u.id = p.unit_of_measure_id
        WHERE p.company_id = ? AND (p.updated_at > ? OR (p.updated_at = ? AND p.id > ?))
        ORDER BY p.updated_at, p.id LIMIT ?""",
        rs -> new ItemsApi.CatalogProduct(rs.getLong("id"), rs.getString("product_no"), rs.getString("name"),
            ProductType.valueOf(rs.getString("type")), rs.getLong("unit_of_measure_id"), rs.getString("unit_code"),
            rs.getString("tax_category_code"), rs.getBoolean("is_enabled"), rs.getBoolean("is_deleted"),
            Timestamps.read(rs, "updated_at")),
        companyId, after, after, afterId, limit);
  }

  /** The register catalog's barcodes changed after (changedAt, id), deleted and disabled ones included. */
  public List<ItemsApi.CatalogBarcode> changedBarcodes(UnitOfWork uow, long companyId, Instant after, long afterId,
      int limit) {
    return Jdbc.queryList(uow, """
        SELECT id, product_id, barcode, lookup_key, quantity, is_enabled, deleted_at IS NOT NULL AS is_deleted,
               updated_at
        FROM product_barcodes
        WHERE company_id = ? AND (updated_at > ? OR (updated_at = ? AND id > ?))
        ORDER BY updated_at, id LIMIT ?""",
        rs -> new ItemsApi.CatalogBarcode(rs.getLong("id"), rs.getLong("product_id"), rs.getString("barcode"),
            rs.getString("lookup_key"), rs.getBigDecimal("quantity"), rs.getBoolean("is_enabled"),
            rs.getBoolean("is_deleted"), Timestamps.read(rs, "updated_at")),
        companyId, after, after, afterId, limit);
  }
}
