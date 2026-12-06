package com.lesconstructionssapete.stempyerpserver.modules.masterdata.items;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemsApi.ProductInfo;
import com.lesconstructionssapete.stempyerpserver.platform.db.Jdbc;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** What the items module reads beyond its own entities. Raw JDBC, no rules. */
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
        SELECT id, product_no, name, type, unit_of_measure_id, unit_amount, currency_id, product_category_id,
               tax_category_code, unit_cost, is_enabled
        FROM products WHERE company_id = ? AND deleted_at IS NULL AND id IN ("""
        + String.join(", ", Collections.nCopies(ids.size(), "?")) + ")",
        rs -> new ProductInfo(rs.getLong("id"), rs.getString("product_no"), rs.getString("name"),
            rs.getLong("unit_of_measure_id"), rs.getBigDecimal("unit_amount"), rs.getLong("currency_id"),
            rs.getLong("product_category_id"), rs.getString("tax_category_code"), rs.getString("type"),
            rs.getBigDecimal("unit_cost"), rs.getBoolean("is_enabled")),
        params.toArray());
  }

  /** The currencies row of the company's base currency (companies.base_currency_code), if there is one. */
  public Optional<Long> findBaseCurrencyId(UnitOfWork uow, long companyId) {
    return Jdbc.queryFirst(uow, """
        SELECT cu.id FROM companies c JOIN currencies cu ON cu.code = c.base_currency_code
        WHERE c.id = ?""", rs -> rs.getLong("id"), companyId);
  }
}
