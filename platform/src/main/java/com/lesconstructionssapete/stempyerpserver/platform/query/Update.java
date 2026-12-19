package com.lesconstructionssapete.stempyerpserver.platform.query;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiConsumer;

import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Condition;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityDefinition;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Field;
import com.lesconstructionssapete.stempyerpserver.platform.entity.FieldType;
import com.lesconstructionssapete.stempyerpserver.platform.write.ServerColumns;
import com.lesconstructionssapete.stempyerpserver.platform.write.WriteContext;

/**
 * A typed UPDATE of one entity's live rows, as a write by the server: the
 * version moves on and updated_at / updated_by are set from the
 * WriteContext, when the entity has them. Like Select, it is limited to the
 * context's company and, on a soft-deleted table, to live rows.
 *
 * <pre>
 * Update.of(ProductBarcode.DEF)
 *     .set(ProductBarcode.IS_PRIMARY, true)
 *     .where(ProductBarcode.DEF.id().eq(id))
 *     .run(uow, ctx);
 *
 * Update.softDelete(ProductBarcode.DEF).where(ProductBarcode.DEF.id().eq(id)).run(uow, ctx);
 * </pre>
 *
 * It publishes no EntityChanged and writes no audit entry: the caller
 * records what it changed, as with hand-written SQL. A condition is
 * required, so a forgotten one can't change every row of the company.
 *
 * Not thread-safe; build one per use.
 */
public final class Update<E> {

  private record Assignment<E, V>(Field<E, V> field, V value) {
  }

  private final EntityDefinition<E> def;
  private final boolean softDelete;
  private final boolean touch;
  private final Map<Field<E, ?>, Assignment<E, ?>> assignments = new LinkedHashMap<>();
  private final List<Condition<E>> where = new ArrayList<>();

  private Update(EntityDefinition<E> def, boolean softDelete, boolean touch) {
    this.def = Objects.requireNonNull(def, "def");
    this.softDelete = softDelete;
    this.touch = touch;
  }

  public static <E> Update<E> of(EntityDefinition<E> def) {
    return new Update<>(def, false, false);
  }

  /**
   * Moves only the version and updated_* on, for a change kept in other
   * tables that is still a change to this row (a document's lines, an
   * account's dimension rules). Fields may be set too.
   */
  public static <E> Update<E> touch(EntityDefinition<E> def) {
    if (def.versionField() == null && def.updatedAtColumn() == null) {
      throw new IllegalStateException(def.name() + " has no version or updated_at to move on");
    }
    return new Update<>(def, false, true);
  }

  /**
   * Soft-deletes the matching live rows: deleted_at is set and live_key
   * cleared (docs/ARCHITECTURE.md §35.5), plus what any update writes.
   */
  public static <E> Update<E> softDelete(EntityDefinition<E> def) {
    if (def.softDeleteColumn() == null) {
      throw new IllegalStateException(def.name() + " has no soft delete");
    }
    return new Update<>(def, true, false);
  }

  /**
   * Sets a field; null writes NULL. Not the id, the version or the audit and
   * soft-delete columns, which the server keeps.
   */
  public <V> Update<E> set(Field<E, V> field, V value) {
    if (def.isHousekeeping(field) || field.column().equals(def.companyColumn())) {
      throw new IllegalArgumentException(def.name() + "." + field.name() + " is kept by the server");
    }
    assignments.put(field, new Assignment<>(field, value));
    return this;
  }

  /** Adds a condition; several are ANDed. */
  public Update<E> where(Condition<E> condition) {
    where.add(Objects.requireNonNull(condition, "condition"));
    return this;
  }

  /** The number of rows changed. */
  public int run(UnitOfWork uow, WriteContext ctx) {
    return statement(ctx).update(uow);
  }

  /**
   * An update per item, in one batch: what this builder sets and its
   * conditions, plus what {@code fill} adds for the item (every item must set
   * the same fields and give conditions of the same shape). The rows each
   * changed, in the items' order; nothing runs for no items.
   *
   * <pre>
   * Update.of(ProductBarcode.DEF).runAll(uow, ctx, rows, (u, r) -&gt; u
   *     .set(ProductBarcode.IS_PRIMARY, r.id() == keep)
   *     .where(ProductBarcode.DEF.id().eq(r.id())));
   * </pre>
   */
  public <T> int[] runAll(UnitOfWork uow, WriteContext ctx, Collection<? extends T> items,
      BiConsumer<Update<E>, ? super T> fill) {
    return Statement.updateAll(uow, statements(ctx, items, fill));
  }

  <T> List<Statement> statements(WriteContext ctx, Collection<? extends T> items,
      BiConsumer<Update<E>, ? super T> fill) {
    List<Statement> rows = new ArrayList<>(items.size());
    for (T item : items) {
      Update<E> row = new Update<>(def, softDelete, touch);
      row.assignments.putAll(assignments);
      row.where.addAll(where);
      fill.accept(row, item);
      rows.add(row.statement(ctx));
    }
    return rows;
  }

  Statement statement(WriteContext ctx) {
    if (where.isEmpty()) {
      throw new IllegalStateException("UPDATE " + def.table() + " needs a condition");
    }
    if (assignments.isEmpty() && !softDelete && !touch) {
      throw new IllegalStateException("UPDATE " + def.table() + " sets nothing");
    }
    List<String> sets = new ArrayList<>();
    List<Bind> binds = new ArrayList<>();
    for (Assignment<E, ?> a : assignments.values()) {
      sets.add(a.field().column() + " = ?");
      binds.add(new Bind(a.field().type(), a.value()));
    }
    if (softDelete) {
      ServerColumns.onSoftDelete(def, ctx, sets, binds);
    }
    ServerColumns.onUpdate(def, ctx, sets, binds);

    StringBuilder sql = new StringBuilder("UPDATE ").append(def.table())
        .append(" SET ").append(String.join(", ", sets))
        .append(" WHERE ").append(def.companyColumn()).append(" = ?");
    binds.add(new Bind(FieldType.LONG, def.companyFor(ctx.companyId())));
    if (def.softDeleteColumn() != null) {
      sql.append(" AND ").append(def.softDeleteColumn()).append(" IS NULL");
    }
    for (Condition<E> c : where) {
      sql.append(" AND ").append(Statement.render(c, binds));
    }
    return new Statement(sql.toString(), binds);
  }
}
