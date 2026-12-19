package com.lesconstructionssapete.stempyerpserver.platform.query;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Condition;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityDefinition;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Field;
import com.lesconstructionssapete.stempyerpserver.platform.entity.FieldType;

/**
 * A typed SELECT on one entity's table, for repositories: the server's own
 * reads, where QueryTranslator answers a client's QUERY. Like it, it always
 * filters on the company (EntityDefinition.companyFor) and, on a soft-deleted
 * table, on live rows unless {@link #includeDeleted()} says otherwise.
 *
 * <pre>
 * List&lt;ProductBarcode&gt; rows = Select.from(ProductBarcode.DEF)
 *     .where(ProductBarcode.PRODUCT_ID.eq(productId))
 *     .orderBy(ProductBarcode.DEF.id())
 *     .forUpdate()
 *     .list(uow, companyId);
 *
 * Optional&lt;BigDecimal&gt; price = Select.from(Product.DEF)
 *     .where(Product.DEF.id().eq(productId))
 *     .first(uow, companyId, Product.UNIT_AMOUNT);
 * </pre>
 *
 * A read of whole entities selects every field the definition declares, so a
 * field added to the definition is read without touching the repository.
 * Joins, aggregates and expressions stay hand-written (platform.db.Jdbc).
 *
 * Not thread-safe; build one per use.
 */
public final class Select<E> {

  private final EntityDefinition<E> def;
  private final List<Condition<E>> where = new ArrayList<>();
  private final List<String> order = new ArrayList<>();
  private Integer limit;
  private long offset;
  private String lock = "";
  private boolean includeDeleted;

  private Select(EntityDefinition<E> def) {
    this.def = Objects.requireNonNull(def, "def");
  }

  public static <E> Select<E> from(EntityDefinition<E> def) {
    return new Select<>(def);
  }

  /** Adds a condition; several are ANDed. */
  public Select<E> where(Condition<E> condition) {
    where.add(Objects.requireNonNull(condition, "condition"));
    return this;
  }

  public Select<E> orderBy(Field<E, ?> field) {
    order.add(field.column() + " ASC");
    return this;
  }

  public Select<E> orderByDesc(Field<E, ?> field) {
    order.add(field.column() + " DESC");
    return this;
  }

  public Select<E> limit(int limit) {
    if (limit < 1) {
      throw new IllegalArgumentException("limit must be at least 1, not " + limit);
    }
    this.limit = limit;
    return this;
  }

  /** Skips the first rows (paging): give an order, and a limit. */
  public Select<E> offset(long offset) {
    if (offset < 0) {
      throw new IllegalArgumentException("offset must be at least 0, not " + offset);
    }
    this.offset = offset;
    return this;
  }

  /** Locks the rows read until the transaction ends (FOR UPDATE). */
  public Select<E> forUpdate() {
    this.lock = " FOR UPDATE";
    return this;
  }

  /**
   * Takes a shared lock on the rows read until the transaction ends (FOR
   * SHARE): others may read them, none may change them.
   */
  public Select<E> forShare() {
    this.lock = " FOR SHARE";
    return this;
  }

  /** Reads soft-deleted rows too. Only for an entity with soft delete. */
  public Select<E> includeDeleted() {
    if (def.softDeleteColumn() == null) {
      throw new IllegalStateException(def.name() + " has no soft delete");
    }
    this.includeDeleted = true;
    return this;
  }

  // ---- whole entities ----

  public List<E> list(UnitOfWork uow, long companyId) {
    List<Field<E, ?>> fields = List.copyOf(def.fields());
    return statement(companyId, fields, limit).query(uow, rs -> def.mapRow(rs, fields));
  }

  /** The first row, if any: give an order when several can match. */
  public Optional<E> first(UnitOfWork uow, long companyId) {
    List<Field<E, ?>> fields = List.copyOf(def.fields());
    return statement(companyId, fields, 1).query(uow, rs -> def.mapRow(rs, fields)).stream().findFirst();
  }

  // ---- one column ----

  /** One column of each row; a NULL is read as null. */
  public <V> List<V> list(UnitOfWork uow, long companyId, Field<E, V> column) {
    FieldType<V> type = column.type();
    return statement(companyId, List.of(column), limit).query(uow, rs -> type.read(rs, column.column()));
  }

  /** One column of the first row: empty when no row matches, or its value is NULL. */
  public <V> Optional<V> first(UnitOfWork uow, long companyId, Field<E, V> column) {
    List<V> values = statement(companyId, List.of(column), 1).query(uow, rs -> column.type().read(rs,
        column.column()));
    return values.isEmpty() ? Optional.empty() : Optional.ofNullable(values.get(0));
  }

  public boolean exists(UnitOfWork uow, long companyId) {
    return !statement(companyId, List.of(), 1).query(uow, rs -> Boolean.TRUE).isEmpty();
  }

  /** The SQL and binds; no columns selects 1. */
  Statement statement(long companyId, List<Field<E, ?>> columns, Integer rowLimit) {
    List<Bind> binds = new ArrayList<>();
    StringBuilder sql = new StringBuilder("SELECT ");
    if (columns.isEmpty()) {
      sql.append('1');
    } else {
      for (int i = 0; i < columns.size(); i++) {
        sql.append(i == 0 ? "" : ", ").append(columns.get(i).column());
      }
    }
    sql.append(" FROM ").append(def.table())
        .append(" WHERE ").append(def.companyColumn()).append(" = ?");
    binds.add(new Bind(FieldType.LONG, def.companyFor(companyId)));
    if (def.softDeleteColumn() != null && !includeDeleted) {
      sql.append(" AND ").append(def.softDeleteColumn()).append(" IS NULL");
    }
    for (Condition<E> c : where) {
      sql.append(" AND ").append(Statement.render(c, binds));
    }
    if (!order.isEmpty()) {
      sql.append(" ORDER BY ").append(String.join(", ", order));
    }
    if (rowLimit != null) {
      sql.append(" LIMIT ?");
      binds.add(new Bind(FieldType.LONG, (long) rowLimit));
      if (offset > 0) {
        sql.append(" OFFSET ?");
        binds.add(new Bind(FieldType.LONG, offset));
      }
    } else if (offset > 0) {
      throw new IllegalStateException("an offset needs a limit");
    }
    sql.append(lock);
    return new Statement(sql.toString(), binds);
  }
}
