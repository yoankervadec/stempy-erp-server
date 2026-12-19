package com.lesconstructionssapete.stempyerpserver.platform.query;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiConsumer;

import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityDefinition;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Field;
import com.lesconstructionssapete.stempyerpserver.platform.write.ServerColumns;
import com.lesconstructionssapete.stempyerpserver.platform.write.WriteContext;

/**
 * A typed INSERT of one entity's rows, as a write by the server: the columns
 * the server keeps are filled as a generic create fills them (ServerColumns:
 * company, version 0, live_key 1, created_* and updated_*), and a field left
 * out gets its declared default.
 *
 * <pre>
 * long id = Insert.into(TaxGroup.DEF)
 *     .set(TaxGroup.CODE, code)
 *     .set(TaxGroup.DESCRIPTION, description)
 *     .run(uow, ctx);
 *
 * // A batch: what the builder sets is shared, the lambda adds each item's own
 * List&lt;Long&gt; ids = Insert.into(TaxGroupLine.DEF)
 *     .set(TaxGroupLine.TAX_GROUP_ID, groupId)
 *     .runAll(uow, ctx, lines, (row, l) -&gt; row
 *         .set(TaxGroupLine.TAX_RATE_ID, l.rateId())
 *         .set(TaxGroupLine.SORT_ORDER, (long) l.sortOrder()));
 * </pre>
 *
 * A required field without a value or a default is refused before anything
 * runs (IllegalStateException: a bug, not a user's mistake). It checks
 * nothing else: no lengths, ranges or references, which the caller's rules
 * and the database's constraints answer. It publishes no EntityChanged and
 * writes no audit entry, as with hand-written SQL.
 *
 * Not for an entity whose company column is its own id (companies), nor for
 * upserts, INSERT ... SELECT or rows with a given id: those stay hand-written.
 *
 * Not thread-safe; build one per use.
 */
public final class Insert<E> {

  private record Assignment<E, V>(Field<E, V> field, V value) {
  }

  private final EntityDefinition<E> def;
  private final Map<Field<E, ?>, Assignment<E, ?>> values = new LinkedHashMap<>();

  private Insert(EntityDefinition<E> def) {
    this.def = Objects.requireNonNull(def, "def");
  }

  public static <E> Insert<E> into(EntityDefinition<E> def) {
    if (def.companyColumn().equals(def.id().column())) {
      throw new IllegalStateException(def.name() + " is scoped by its own id: insert it by hand");
    }
    return new Insert<>(def);
  }

  /**
   * Sets a field; null writes NULL. Not the id, the version, the company or
   * the audit and soft-delete columns, which the server keeps.
   */
  public <V> Insert<E> set(Field<E, V> field, V value) {
    if (def.field(field.name()).orElse(null) != field) {
      throw new IllegalArgumentException(field.name() + " is not a field of " + def.name());
    }
    if (serverKept(field)) {
      throw new IllegalArgumentException(def.name() + "." + field.name() + " is kept by the server");
    }
    values.put(field, new Assignment<>(field, value));
    return this;
  }

  /** Inserts the row: its new id. */
  public long run(UnitOfWork uow, WriteContext ctx) {
    return statement(ctx).insert(uow);
  }

  /**
   * Inserts a row per item, in one batch: what this builder sets, plus what
   * {@code fill} sets for the item (every item must set the same fields). The
   * new ids, in the items' order; nothing runs for no items.
   */
  public <T> List<Long> runAll(UnitOfWork uow, WriteContext ctx, Collection<? extends T> items,
      BiConsumer<Insert<E>, ? super T> fill) {
    return Statement.insertAll(uow, statements(ctx, items, fill));
  }

  <T> List<Statement> statements(WriteContext ctx, Collection<? extends T> items,
      BiConsumer<Insert<E>, ? super T> fill) {
    List<Statement> rows = new ArrayList<>(items.size());
    for (T item : items) {
      Insert<E> row = new Insert<>(def);
      row.values.putAll(values);
      fill.accept(row, item);
      rows.add(row.statement(ctx));
    }
    return rows;
  }

  Statement statement(WriteContext ctx) {
    Map<Field<E, ?>, Assignment<E, ?>> row = new LinkedHashMap<>(values);
    // The schema has no column defaults (docs/ARCHITECTURE.md §35.1): a field left out gets its declared one.
    for (Field<E, ?> f : def.fields()) {
      if (!row.containsKey(f) && f.defaultValue() != null) {
        row.put(f, withDefault(f));
      }
    }
    for (Field<E, ?> f : def.fields()) {
      Assignment<E, ?> a = row.get(f);
      if (f.isRequired() && !serverKept(f) && (a == null || a.value() == null)) {
        throw new IllegalStateException(def.name() + "." + f.name() + " is required");
      }
    }

    List<String> columns = new ArrayList<>();
    List<Bind> binds = new ArrayList<>();
    for (Assignment<E, ?> a : row.values()) {
      columns.add(a.field().column());
      binds.add(new Bind(a.field().type(), a.value()));
    }
    ServerColumns.onInsert(def, ctx, columns, binds);
    String sql = "INSERT INTO " + def.table() + " (" + String.join(", ", columns) + ") VALUES ("
        + String.join(", ", columns.stream().map(c -> "?").toList()) + ")";
    return new Statement(sql, binds);
  }

  /** Filled by ServerColumns, never set. */
  private boolean serverKept(Field<E, ?> f) {
    return def.isHousekeeping(f) || f.column().equals(def.companyColumn());
  }

  private static <E, V> Assignment<E, V> withDefault(Field<E, V> f) {
    return new Assignment<>(f, f.defaultValue());
  }
}
